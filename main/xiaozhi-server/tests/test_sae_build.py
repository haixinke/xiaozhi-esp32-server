"""用离线 Docker 替身验证真实打包入口和缓存失效规则。"""
import os
import re
import shutil
import subprocess
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[3]
SCRIPTS = Path("docs/aliyun/sae-deployment/scripts")
SERVICE = Path("main/xiaozhi-server")

# 不记录登录参数或标准输入，模拟 ACR 返回的不同错误。
DOCKER = """#!/bin/bash
if [[ "$1" == login ]]; then
    read -r value
    [[ "$value" == "$ACR_PASSWORD" ]]
    exit
fi
echo "$*" >> "$HOME/calls"
case "$1 $2" in
    "buildx inspect")
        [[ "$MODE" != new ]] || exit 1
        [[ "$MODE" != stopped || "$*" != *"--bootstrap"* ]] ;;
    "buildx imagetools")
        case "$MODE" in
            hit) exit 0 ;;
            network) echo 'ERROR: helper: not found in PATH' >&2; exit 1 ;;
            denied) echo 'ERROR: unauthorized' >&2; exit 1 ;;
            *) echo "ERROR: ${!#}: not found" >&2; exit 1 ;;
        esac ;;
    "buildx build")
        [[ "$MODE" != failed || "$*" != *"--target dependencies"* ]] ;;
esac
"""


@pytest.fixture
def release(tmp_path):
    # 在临时仓库里修改依赖，确保测试不触碰工作区及真实 Docker 配置。
    (tmp_path / "scripts").mkdir()
    for service in ("xiaozhi", "manager", "web"):
        shutil.copy(ROOT / f"scripts/run-build-{service}.sh", tmp_path / "scripts")
    shutil.copytree(ROOT / SCRIPTS, tmp_path / SCRIPTS)
    (tmp_path / SERVICE).mkdir(parents=True)
    for name in ("Dockerfile", "requirements.txt"):
        shutil.copy(ROOT / SERVICE / name, tmp_path / SERVICE)
    for service in ("manager-api", "manager-web"):
        folder = tmp_path / "main" / service
        folder.mkdir()
        shutil.copy(ROOT / "main" / service / "Dockerfile", folder)
    (tmp_path / "main/manager-api/pom.xml").write_text("<project/>")
    fonts = tmp_path / "main/manager-web/public/generator/static/fonts"
    fonts.mkdir(parents=True)
    (fonts / "example.ttf").write_bytes(b"font")
    docker = tmp_path / "docker"
    docker.write_text(DOCKER)
    docker.chmod(0o700)

    def run(mode="hit", success=True, entry="scripts/run-build-xiaozhi.sh", **options):
        calls = tmp_path / "calls"
        calls.write_text("")
        env = {
            "PATH": f"{tmp_path}:{os.environ['PATH']}",
            "HOME": str(tmp_path),
            "VERSION": "egg-1.13",
            "ACR_PASSWORD": "test-only",
            "MODE": mode,
        }
        result = subprocess.run(
            ["bash", entry], cwd=tmp_path,
            env={**env, **options}, capture_output=True, text=True, timeout=10,
        )
        assert "test-only" not in result.stdout + result.stderr
        assert (result.returncode == 0) == success, result.stderr
        lines = calls.read_text().splitlines()
        assert not any("buildx rm" in line for line in lines)
        return lines, [line for line in lines if line.startswith("buildx build ")]

    return run


def test_hit_skips_dependencies(release):
    calls, builds = release()
    assert any("imagetools inspect" in line for line in calls)
    assert len(builds) == 1
    assert "--build-arg RUNTIME_BASE=" in builds[0]
    assert "/xiaozhi-server:egg-1.13" in builds[0]


def test_cold_build_uses_private_config_and_publishes_in_order(release, tmp_path):
    config = tmp_path / ".config/xiaozhi-server/buildkitd.toml"
    config.parent.mkdir(parents=True)
    config.touch()
    calls, builds = release("new")
    assert any("buildx create" in line and str(config) in line for line in calls)
    assert len(builds) == 2
    assert "--target dependencies" in builds[0]
    base = builds[0].split("-t ")[1].split()[0]
    assert "/xiaozhi-server:deps-" in base
    assert f"RUNTIME_BASE={base}" in builds[1]
    for build in builds:
        assert "--builder sae-xiaozhi" in build
        assert "--platform linux/amd64" in build
        assert "--provenance=false" in build
        assert "--push" in build


def test_cache_key(release, tmp_path):
    def key(**env):
        _, builds = release(**env)
        return re.search(r":deps-([a-f0-9]+)", builds[-1]).group(1)

    original = key()
    (tmp_path / SERVICE / "app.py").write_text("print('changed')")
    assert key(VERSION="egg-1.14") == original
    assert key(PLATFORM="linux/arm64") != original
    with (tmp_path / SERVICE / "requirements.txt").open("a") as stream:
        stream.write("\nexample==1.0\n")
    changed = key()
    assert changed != original
    dockerfile = tmp_path / SERVICE / "Dockerfile"
    dockerfile.write_text(dockerfile.read_text().replace("ffmpeg", "ffmpeg git"))
    assert key() != changed
    updated = key()
    with dockerfile.open("a") as stream:
        stream.write("\nENV TEST=1\n")
    assert key() == updated


@pytest.mark.parametrize(
    "mode,count", [("denied", 0), ("network", 0), ("stopped", 0), ("failed", 1)]
)
def test_no_application_push_on_failure(release, mode, count):
    _, builds = release(mode, success=False)
    assert len(builds) == count


def test_explicit_refresh(release):
    _, builds = release(REFRESH_DEPS="1")
    assert len(builds) == 2
    assert "--pull" in builds[0] and "--no-cache" in builds[0]


def test_prevent_base_overwrite(release):
    calls, builds = release(VERSION="deps-test", success=False)
    assert not calls and not builds


def test_default_builder_config(release):
    calls, _ = release("new")
    assert any(
        "buildx create" in line and f"{SCRIPTS}/buildkitd.toml" in line
        for line in calls
    )


@pytest.mark.parametrize(
    "script,service,dependency",
    [
        ("manager", "manager-api", "pom.xml"),
        ("web", "manager-web", "public/generator/static/fonts/example.ttf"),
    ],
)
def test_manager_releases(release, tmp_path, script, service, dependency):
    # 从原始命令入口验证首次构建、后续复用、依赖变化和强制更新。
    entry = f"scripts/run-build-{script}.sh"
    folder = tmp_path / "main" / service
    calls, cold = release("new", entry=entry)
    assert not any("buildx use" in line for line in calls)
    assert len(cold) == 2 and "--target dependencies" in cold[0]
    base = cold[0].split("-t ")[1].split()[0]
    assert f"/{service}:deps-" in base
    assert f"RUNTIME_BASE={base}" in cold[1]
    for build in cold:
        assert "--builder sae-manager" in build
        assert "--platform linux/amd64" in build
        assert "--provenance=false" in build and "--push" in build
        assert str(folder) in build

    (folder / "src").mkdir()
    (folder / "src/change").touch()
    _, warm = release(entry=entry, VERSION="v2")
    assert len(warm) == 1 and f"RUNTIME_BASE={base}" in warm[0]
    assert f"/{service}:v2" in warm[0]
    (folder / dependency).write_text("new dependency")
    _, changed = release(entry=entry)
    assert base not in changed[0]
    _, forced = release(entry=entry, REFRESH_DEPS="1")
    assert len(forced) == 2 and "--no-cache" in forced[0]
    _, denied = release("denied", entry=entry, success=False)
    assert not denied


def test_api_build_secret(release, tmp_path):
    cert = tmp_path / ".claude-code-router/app-data/certs/ca.pem"
    cert.parent.mkdir(parents=True)
    cert.touch()
    _, builds = release("new", entry="scripts/run-build-manager.sh")
    assert len(builds) == 2
    assert all(f"--secret id=ccr-ca,src={cert}" in line for line in builds)
    _, web = release(entry="scripts/run-build-web.sh")
    assert "--secret" not in web[0]


def test_missing_credentials(release):
    calls, _ = release(entry=SCRIPTS / "build-push-manager-web.sh", success=False)
    assert not calls
