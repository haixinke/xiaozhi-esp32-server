#!/bin/bash
# 保持当前工作目录，以便旧工作树也可调用主目录的脚本。
exec python3 -B "$(dirname "$0")/orca_worktree.py" archive "$@"
