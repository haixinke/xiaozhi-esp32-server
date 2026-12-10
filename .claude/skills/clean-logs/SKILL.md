---
name: clean-logs
description: 清理项目日志目录的旧日志。覆盖 main/manager-api/logs/、main/xiaozhi-server/logs/。默认保留最近 7 天。rotated 文件（带 .YYYY-MM-DD.N.log 后缀）按文件名日期判断，活跃日志（api.log/app.log/error.log 等无日期后缀文件）永远跳过。用户说"清理日志"/"删除旧日志"/"clean logs"/"日志目录太大"/"释放日志空间"时使用。执行前先 dry-run 列出待删文件给用户确认，再实际删除。
---

# Clean Logs

清理以下两处旧日志：

- `main/manager-api/logs/`
- `main/xiaozhi-server/logs/`

## 保留策略

- **按天数保留**：默认最近 **7 天**。用户可通过参数覆盖（如 "保留 3 天"）。
- **活跃文件跳过**：`api.log`、`app.log`、`error.log`、`manager-api.log`、`xiaozhi-esp32-api.log` 等无日期后缀文件不动 —— 应用可能正在写入。
- **Rotated 文件识别**（manager-api / xiaozhi-server）：文件名匹配 `*.<YYYY-MM-DD>.<N>.log`，按**文件名内嵌日期**判断，不依赖 mtime（mtime 会被压缩/复制改变）。
- **非日志文件跳过**：`.DS_Store`、`app.pid`、未识别的子目录不动。

## 执行流程

1. **Dry-run 列出**：先扫所有目录，列出待删文件及大小、总释放空间。**不删任何东西**。
2. **报告并确认**：把清单给用户看，等明确确认（"删"/"确认"/"yes"）再执行。
3. **执行删除**：调 `scripts/clean_logs.py --days <N> --apply`。
4. **汇报结果**：删了几个、释放多少、剩余多少。

## 用法

```bash
# Dry-run（默认）
python3 .claude/skills/clean-logs/scripts/clean_logs.py --days 7

# 实际删除
python3 .claude/skills/clean-logs/scripts/clean_logs.py --days 7 --apply

# 额外加 rotated 目录
python3 .claude/skills/clean-logs/scripts/clean_logs.py --days 7 --dir main/manager-web/logs
```

## 边界

- 目录不存在不报错，记 0 个文件继续
- 删除失败的文件单独列出，不影响其他
- rotated 目录只扫顶层不递归
