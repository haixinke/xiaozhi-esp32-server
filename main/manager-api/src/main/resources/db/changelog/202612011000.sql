-- 邀请码渠道下线（蛋宝宝免费领取与邀请码下线 spec，ticket 04）：
-- 历史邀请码宠物统一迁移为 FREE，使其按 FREE 口径参与 NFC 渠道互斥替换（ADR 0007 沿用至 FREE）。
-- 变更只更新 ai_pet.source 取值与该列注释，宠物 ID、归属、原型、删除状态等业务列保持原值；
-- 历史邀请码、核销与 NFC 领取记录不受影响。
-- 上线顺序要求：必须先停止仍会写入 INVITE_CODE 的旧版后端，再执行本变更并核对 INVITE_CODE 已清零，
-- 避免新旧版本并行期间产生漏迁。

-- 含已逻辑删除行：不带 deleted_at 过滤，确保历史邀请码宠物全部转为 FREE
UPDATE `ai_pet` SET `source` = 'FREE' WHERE `source` = 'INVITE_CODE';

-- 同步 source 列注释：去掉 INVITE_CODE 取值，新增 FREE 取值
ALTER TABLE `ai_pet` MODIFY COLUMN `source` VARCHAR(32) NOT NULL COMMENT '创建来源: FREE-免费领取, NFC-NFC触碰领取, DEVICE_BIRTH-设备出生';
