-- 共享写真配额与幂等：ai_image_task 增加场景、请求标识、模板版本快照
-- scene 存量与旧请求默认 portrait；request_id 可空，历史任务为 NULL，唯一索引允许多条 NULL
-- template_version 可空，历史任务 NULL 表示沿用旧模板
ALTER TABLE `ai_image_task`
    ADD COLUMN `scene` VARCHAR(32) NOT NULL DEFAULT 'portrait' COMMENT '生图场景: portrait-普通写真(存量默认), natural_lesson-自然课合影' AFTER `pet_id`,
    ADD COLUMN `request_id` VARCHAR(64) NULL COMMENT '客户端幂等请求标识(同账号唯一, 可空)' AFTER `scene`,
    ADD COLUMN `template_version` VARCHAR(32) NULL COMMENT '生成模板版本快照(NULL=历史旧模板)' AFTER `request_id`;

ALTER TABLE `ai_image_task`
    ADD UNIQUE KEY `uk_image_task_user_request` (`user_id`, `request_id`);
