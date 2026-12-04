-- NFC egg number (ticket nfc-egg-number):
-- ai_pet add nullable egg_no for globally unique NFC claim number;
-- history/free/device-birth/deleted rows keep NULL (MySQL allows multiple NULLs).
-- new single-row sequence table pdc_egg_no_sequence starts at 1;
-- claim transaction takes FOR UPDATE row lock, rollback does not consume number.

ALTER TABLE `ai_pet`
    ADD COLUMN `egg_no` INT NULL COMMENT 'NFC egg claim number, globally unique, only assigned on successful NFC claim' AFTER `source`;

ALTER TABLE `ai_pet`
    ADD UNIQUE KEY `uk_ai_pet_egg_no` (`egg_no`);

CREATE TABLE IF NOT EXISTS `pdc_egg_no_sequence` (
    `id` TINYINT NOT NULL COMMENT 'single-row primary key, always 1',
    `next_no` INT NOT NULL COMMENT 'next number to assign, first claim gets 1',
    PRIMARY KEY (`id`),
    CONSTRAINT `chk_pdc_egg_no_sequence_singleton` CHECK (`id` = 1),
    CONSTRAINT `chk_pdc_egg_no_sequence_positive` CHECK (`next_no` >= 1)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='NFC egg number global sequence, single row';

INSERT IGNORE INTO `pdc_egg_no_sequence` (`id`, `next_no`) VALUES (1, 1);
