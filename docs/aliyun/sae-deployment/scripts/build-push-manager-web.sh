#!/usr/bin/env bash
# 构建并推送 manager-web（前端控制台）镜像到 ACR
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
source "${SCRIPT_DIR}/_common.sh"

publish_service manager-web
