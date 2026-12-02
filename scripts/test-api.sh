#!/usr/bin/env bash
# ============================================================================
# manager-api（后端服务）测试执行器（本地运行）
# ============================================================================
#
# 使用方法：
#   bash scripts/test-api.sh                                  # 跑整个 manager-api 模块
#   bash scripts/test-api.sh ImageGenTaskServiceImplTest      # 跑单个测试类
#   bash scripts/test-api.sh ImageGenTaskServiceImplTest,ImageGenExecutorTest  # 多类，逗号分隔
#   bash scripts/test-api.sh PetAdoptionModuleTest#testCreateFreeEgg           # 单方法
#
# 输出：固定过滤为 Tests run / BUILD / ERROR 关键行，避免 agent 每次现想 grep pattern
# ============================================================================

set -euo pipefail

# 脚本所在目录的上一级 = 仓库根
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT/main/manager-api"

TEST_PATTERN="${1:-}"

# pom.xml 第 32 行默认 <skipTests>true</skipTests>，必须显式 -DskipTests=false 才会真正跑测试
if [ -z "$TEST_PATTERN" ]; then
  echo ">>> 运行 manager-api 全部测试"
  mvn test -DskipTests=false 2>&1 | grep -E "Tests run:|BUILD|ERROR|FAIL|Tests are skipped" | tail -40
else
  echo ">>> 运行测试: $TEST_PATTERN"
  mvn test -Dtest="$TEST_PATTERN" -DskipTests=false 2>&1 | grep -E "Tests run:|BUILD|ERROR|FAIL|Tests are skipped" | tail -40
fi
