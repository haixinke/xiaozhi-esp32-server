#!/usr/bin/env bash
# 共享函数：ACR 登录 + buildx 构建器准备
# 由 build-push-xiaozhi-server.sh 和 build-push-manager-api.sh source 引入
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

# 其他服务沿用原来的默认构建器。
init() {
  _acr_login
  _prepare_builder sae-builder "$(dirname "${BASH_SOURCE[0]}")/buildkitd.toml"
  docker buildx use sae-builder
  echo "版本: ${VERSION}  平台: ${PLATFORM}  仓库: ${REGISTRY}"
}
