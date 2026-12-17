#!/usr/bin/env bash
# 聊天服务和依赖镜像共用同一个 ACR 仓库，无需另建仓库。
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
source "${SCRIPT_DIR}/_common.sh"

publish_service xiaozhi-server
