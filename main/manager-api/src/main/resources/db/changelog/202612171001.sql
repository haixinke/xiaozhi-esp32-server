-- 免费宠物重逢核销记录（ticket 02）：仅记录已核销事实，事务提交前必须有证号。
-- 账号 user_id、资格标识 offer_id、证号 keeper_no 分别唯一；keeper_no 允许为空以支持
-- 插入取号后在同一事务内回填，唯一索引允许多条 NULL。
CREATE TABLE IF NOT EXISTS `ai_pet_reunion` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '核销记录主键，证号由该自增主键派生',
    `user_id` BIGINT NOT NULL COMMENT '账号ID，按账号永久唯一',
    `offer_id` VARCHAR(128) NOT NULL COMMENT '服务端可验证的资格标识，绑定账号、原宠物和活动截止时间',
    `original_pet_id` VARCHAR(32) NOT NULL COMMENT '被替换的原免费宠物ID',
    `new_pet_id` VARCHAR(32) NULL COMMENT '重逢创建的新宠物ID',
    `keeper_no` VARCHAR(32) NULL COMMENT '天使饲养员证号，最少六位十进制字符串，不回收',
    `request_fingerprint` VARCHAR(64) NULL COMMENT '规范化请求内容摘要（SHA-256）',
    `create_date` DATETIME NULL COMMENT '核销创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_ai_pet_reunion_user_id` (`user_id`),
    UNIQUE KEY `uk_ai_pet_reunion_offer_id` (`offer_id`),
    UNIQUE KEY `uk_ai_pet_reunion_keeper_no` (`keeper_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='免费宠物重逢核销记录表';
