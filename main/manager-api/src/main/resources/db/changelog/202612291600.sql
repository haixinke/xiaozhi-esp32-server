-- 供评测区分安全拒绝和技术故障，历史任务不从展示文案推断分类。
ALTER TABLE ai_image_task
    ADD COLUMN failure_code VARCHAR(40) NULL COMMENT '生图失败分类';
