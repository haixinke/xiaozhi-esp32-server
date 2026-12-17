#!/usr/bin/env bash
# 共享函数：ACR 登录 + buildx 构建器准备
# 由 SAE 发布和镜像转存脚本共用。
set -euo pipefail

# ====== 配置区 ======
REGISTRY=crpi-wvrvx27whligoca7.cn-shanghai.personal.cr.aliyuncs.com/companion-ai
VERSION=${VERSION:-$(git rev-parse --short HEAD)}
PLATFORM=${PLATFORM:-linux/amd64}
PROJECT_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)"

# ====== 登录 ACR ======
_acr_login() {
  if [ -z "${ACR_USERNAME:-}" ] || [ -z "${ACR_PASSWORD:-}" ]; then
    echo "❌ 请先设置环境变量 ACR_USERNAME 和 ACR_PASSWORD"
    echo "   export ACR_USERNAME=<你的阿里云账号>"
    echo "   export ACR_PASSWORD=<你的密码或RAM子账号AccessKey>"
    exit 1
  fi
  echo "$ACR_PASSWORD" | docker login "$REGISTRY" -u "$ACR_USERNAME" --password-stdin
}

# ====== 准备 buildx 构建器 ======
_prepare_builder() {
  local name="$1" config="$2"

  # 已有构建器只尝试启动，临时错误时保留缓存卷并返回失败。
  if docker buildx inspect "$name" >/dev/null 2>&1; then
    docker buildx inspect "$name" --bootstrap >/dev/null
  else
    docker buildx create --name "$name" --bootstrap \
      --driver docker-container --buildkitd-config "$config"
  fi
}

# 镜像转存入口沿用原来的默认构建器。
init() {
  _acr_login
  _prepare_builder sae-builder "$(dirname "${BASH_SOURCE[0]}")/buildkitd.toml"
  docker buildx use sae-builder
  echo "版本: ${VERSION}  平台: ${PLATFORM}  仓库: ${REGISTRY}"
}

# 只计算运行依赖的输入。保留聊天服务原有的摘要格式，避免重复推送。
_dependency_hash() (
  cd "$PROJECT_ROOT/main/$1"
  export LC_ALL=C
  {
    printf '%s\n' "$PLATFORM"
    sed '/^FROM ${RUNTIME_BASE} AS runner$/,$d' Dockerfile
    case "$1" in
      xiaozhi-server) cat requirements.txt ;;
      manager-api) cat pom.xml ;;
      manager-web) shasum -a 256 public/generator/static/fonts/*.ttf ;;
    esac
  } | shasum -a 256 | cut -c 1-24
)

# 保留 ACR 所需的 provenance 设置，证书只在后端编译阶段挂载。
_push_image() {
  local service="$1" builder="$2"
  shift 2
  local cert="$HOME/.claude-code-router/app-data/certs/ca.pem"
  if [[ "$service" == manager-api && -f "$cert" ]]; then
    set -- --secret "id=ccr-ca,src=$cert" "$@"
  fi
  docker buildx build --builder "$builder" --platform "$PLATFORM" \
    --provenance=false --push "$@" "$PROJECT_ROOT/main/$service"
}

# 同一仓库使用 deps- 标签复用运行依赖，业务版本始终单独发布。
publish_service() {
  local service="$1" builder=sae-manager
  local config="$HOME/.config/xiaozhi-server/buildkitd.toml"
  local image="$REGISTRY/$service" hash base details
  if [[ "$VERSION" == deps-* ]]; then
    echo "deps- 前缀仅用于依赖镜像，请更换业务版本号。" >&2
    return 1
  fi
  if [[ "$service" == xiaozhi-server ]]; then
    builder=sae-xiaozhi
  fi
  if [[ ! -f "$config" ]]; then
    config="$(dirname "${BASH_SOURCE[0]}")/buildkitd.toml"
  fi
  hash=$(_dependency_hash "$service")
  base="$image:deps-$hash"

  _acr_login
  unset ACR_PASSWORD
  _prepare_builder "$builder" "$config"
  if [[ "${REFRESH_DEPS:-0}" == 1 ]]; then
    _push_image "$service" "$builder" --pull --no-cache --target dependencies -t "$base"
  elif details=$(docker buildx imagetools inspect --builder "$builder" "$base" 2>&1); then
    echo "复用 $service 依赖镜像 deps-$hash"
  else
    # 认证、网络等异常直接退出，避免误判为需要重新发布。
    case "$details" in
      *"$base: not found"|*"manifest unknown"*|*"MANIFEST_UNKNOWN"*)
        echo "首次构建 $service 依赖镜像 deps-$hash"
        _push_image "$service" "$builder" --target dependencies -t "$base"
        ;;
      *)
        echo "查询 ACR 依赖镜像失败，请检查仓库权限和网络连接。" >&2
        return 1
        ;;
    esac
  fi

  _push_image "$service" "$builder" --build-arg "RUNTIME_BASE=$base" -t "$image:$VERSION"
  echo "已推送 $service:$VERSION ($PLATFORM)"
}
