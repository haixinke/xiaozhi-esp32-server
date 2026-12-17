#!/usr/bin/env bash
# 聊天服务和依赖镜像共用同一个 ACR 仓库，无需另建仓库。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
source "${SCRIPT_DIR}/_common.sh"

# 防止业务版本覆盖依赖标签。
if [[ "$VERSION" == deps-* ]]; then
  echo "deps- 前缀仅用于依赖镜像，请更换业务版本号。" >&2
  exit 1
fi

CONTEXT="${PROJECT_ROOT}/main/xiaozhi-server"
IMAGE="${REGISTRY}/xiaozhi-server"
BUILDER=sae-xiaozhi
CONFIG="$HOME/.config/xiaozhi-server/buildkitd.toml"
if [[ ! -f "$CONFIG" ]]; then
  CONFIG="$SCRIPT_DIR/buildkitd.toml"
fi

# 仅依赖阶段、平台或依赖清单发生变化时才生成新标签。
deps_hash=$(
  {
    printf '%s\n' "$PLATFORM"
    sed '/^FROM ${RUNTIME_BASE} AS runner$/,$d' "$CONTEXT/Dockerfile"
    cat "$CONTEXT/requirements.txt"
  } | shasum -a 256 | cut -c 1-24
)
BASE="$IMAGE:deps-$deps_hash"

_acr_login
_prepare_builder "$BUILDER" "$CONFIG"

# 关闭 ACR 不接受的 provenance attestation，两次构建复用同一个缓存卷。
build() {
  docker buildx build --builder "$BUILDER" --platform "$PLATFORM" \
    --provenance=false --push "$@" "$CONTEXT"
}

if [[ "${REFRESH_DEPS:-0}" == 1 ]]; then
  # 允许在依赖文件未变化时主动更新 Python 和系统安全补丁。
  build --pull --no-cache --target dependencies -t "$BASE"
elif details=$(docker buildx imagetools inspect --builder "$BUILDER" "$BASE" 2>&1); then
  echo "复用 ACR 依赖镜像 deps-$deps_hash"
else
  # 认证、网络等异常直接退出，避免把查询失败误判为需要重新发布。
  case "$details" in
    *"$BASE: not found"|*"manifest unknown"*|*"MANIFEST_UNKNOWN"*)
      echo "首次构建依赖镜像 deps-$deps_hash"
      build --target dependencies -t "$BASE"
      ;;
    *)
      echo "查询 ACR 依赖镜像失败，请检查仓库权限和网络连接。" >&2
      exit 1
      ;;
  esac
fi

build --build-arg "RUNTIME_BASE=$BASE" -t "$IMAGE:$VERSION"
echo "已推送 xiaozhi-server:$VERSION ($PLATFORM)"
