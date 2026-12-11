-- 收藏卡服务持有宠物行锁并检查 URL，旧库可以移除超出 MySQL 键长限制的唯一索引。
ALTER TABLE `ai_pet_collection_card` DROP INDEX `uk_pet_card_image`;
