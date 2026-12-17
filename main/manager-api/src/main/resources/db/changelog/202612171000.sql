-- 免费领养/重逢的相遇记录：每只宠物最多一条，与建蛋同事务写入
CREATE TABLE IF NOT EXISTS `ai_pet_encounter` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '自增主键',
    `user_id` BIGINT NOT NULL COMMENT '归属用户ID',
    `pet_id` VARCHAR(32) NOT NULL COMMENT '关联宠物ID，每只宠物唯一',
    `egg_index` INT NOT NULL COMMENT '选蛋编号 0-6',
    `egg_asset_key` VARCHAR(64) NOT NULL COMMENT '蛋图资源标识 egg-0..egg-6',
    `gift_type` VARCHAR(16) NOT NULL COMMENT '第一份礼物: music/crayon/shell/blanket',
    `trait` VARCHAR(16) NOT NULL COMMENT '相遇性格: 活泼/慢热/好奇/温柔',
    `beats` VARCHAR(255) NOT NULL DEFAULT '[]' COMMENT '受限节拍 JSON 数组，最多 8 个毫秒整数',
    `met_at` DATETIME NOT NULL COMMENT '相遇时间',
    `collected` TINYINT NOT NULL DEFAULT 1 COMMENT '是否已签章：1 是 0 否',
    `creator` BIGINT NULL COMMENT '创建者',
    `create_date` DATETIME NULL COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ai_pet_encounter_pet_id` (`pet_id`),
    INDEX `idx_ai_pet_encounter_user_id` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='蛋宝宝相遇记录';
