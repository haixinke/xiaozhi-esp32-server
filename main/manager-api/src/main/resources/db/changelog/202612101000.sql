-- 草地寻蛋登记为活动游戏类型（ticket grass-find-egg-activity）：
-- 破壳后从百宝箱活动入口以纯玩模式进入 pages/lesson/lesson，与孵化期共用同一页面。
-- 只新增字典项，ai_game 游戏记录由运营在智控台配置（内部游戏 / 活动入口 / 赚 0 花 0）。
-- 幂等：只按本 changeset 自己的 id 精确删除后插入，不整批删除 106 类型，
-- 避免误删运营后续添加的其他游戏类型字典项。

delete from `sys_dict_data` where `id` = 106006;
INSERT INTO `sys_dict_data` (`id`, `dict_type_id`, `dict_label`, `dict_value`, `remark`, `sort`, `creator`, `create_date`, `updater`, `update_date`) VALUES
(106006, 106, '草地寻蛋', 'GRASS_FIND_EGG', '', 6, 1, NOW(), 1, NOW());