-- 按 user_id 清理普通用户的账号及个人业务数据。
-- 基线：2026-11-09 开发库元数据，Liquibase 最新注册迁移 202611051000。
-- 必须在同一连接执行。执行期间暂停该用户登录、设备上报及异步任务写入。
-- 本脚本不使用临时表，兼容当前 SeekDB。当前库无物理外键，部分关联载荷须先删。
-- 这里只清理数据库记录。OSS、Redis、RAGFlow 远端数据须按引用另行清理。

-- @section precheck
-- 第 0 步：只读预检。确认账号是目标普通用户，以下计数符合预期。
SELECT id, super_admin FROM sys_user WHERE id = @uid_num;

SELECT 'ai_agent' AS tbl, COUNT(*) AS cnt FROM ai_agent WHERE user_id = @uid_num
UNION ALL SELECT 'ai_device', COUNT(*) FROM ai_device WHERE user_id = @uid_num
UNION ALL SELECT 'ai_pet_including_deleted', COUNT(*) FROM ai_pet WHERE user_id = @uid_num
UNION ALL SELECT 'ai_wechat_user', COUNT(*) FROM ai_wechat_user WHERE user_id = @uid_num
UNION ALL SELECT 'ai_payment_order', COUNT(*) FROM ai_payment_order WHERE user_id = @uid_num
UNION ALL SELECT 'ai_star_account', COUNT(*) FROM ai_star_account WHERE user_id = @uid_num
UNION ALL SELECT 'ai_star_transaction', COUNT(*) FROM ai_star_transaction WHERE user_id = @uid_num
UNION ALL SELECT 'ai_star_daily_reward', COUNT(*) FROM ai_star_daily_reward WHERE user_id = @uid_num
UNION ALL SELECT 'ai_listen_answer', COUNT(*) FROM ai_listen_answer WHERE user_id = @uid_num
UNION ALL SELECT 'ai_daily_note_opened', COUNT(*) FROM ai_daily_note_opened WHERE user_id = @uid_num
UNION ALL SELECT 'ai_drawing_session', COUNT(*) FROM ai_drawing_session WHERE user_id = @uid_num
UNION ALL SELECT 'ai_image_task', COUNT(*) FROM ai_image_task WHERE user_id = @uid_num
UNION ALL SELECT 'ai_invite_code_owned', COUNT(*) FROM ai_invite_code WHERE owner_user_id = @uid_num
UNION ALL SELECT 'ai_rag_dataset_created', COUNT(*) FROM ai_rag_dataset WHERE creator = @uid_num
UNION ALL SELECT 'nfc_assets_claimed', COUNT(*) FROM pdc_nfc_asset WHERE claimed_user_id = @uid_num;

-- 应为 0：若他人的设备引用本人智能体，或他人宠物引用本人设备，先处理归属异常。
SELECT 'other_devices_using_agents' AS conflict, COUNT(*) AS cnt
FROM ai_device d
WHERE NOT (d.user_id <=> @uid_num)
  AND d.agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num)
UNION ALL
SELECT 'other_pets_using_devices', COUNT(*)
FROM ai_pet p
WHERE NOT (p.user_id <=> @uid_num)
  AND p.device_id IN (SELECT id FROM ai_device WHERE user_id = @uid_num);

-- @section cleanup
-- 第 1 步：对话载荷。保留仍被其他智能体或未知归属记录引用的音频/标题。
-- 当前库无物理外键，先删载荷以保留 history/voice_print 的关联查找依据。
DELETE FROM ai_agent_chat_audio
WHERE (
    id IN (
        SELECT audio_id FROM ai_agent_chat_history
        WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num)
          AND audio_id IS NOT NULL
    )
    OR id IN (
        SELECT audio_id FROM ai_agent_voice_print
        WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num)
          AND audio_id IS NOT NULL
    )
)
AND NOT EXISTS (
    SELECT 1 FROM ai_agent_chat_history h
    WHERE h.audio_id = ai_agent_chat_audio.id
      AND NOT EXISTS (
          SELECT 1 FROM ai_agent a WHERE a.id = h.agent_id AND a.user_id = @uid_num
      )
)
AND NOT EXISTS (
    SELECT 1 FROM ai_agent_voice_print v
    WHERE v.audio_id = ai_agent_chat_audio.id
      AND NOT EXISTS (
          SELECT 1 FROM ai_agent a WHERE a.id = v.agent_id AND a.user_id = @uid_num
      )
);

DELETE FROM ai_agent_chat_title
WHERE session_id IN (
    SELECT session_id FROM ai_agent_chat_history
    WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num)
      AND session_id IS NOT NULL
)
AND NOT EXISTS (
    SELECT 1 FROM ai_agent_chat_history h
    WHERE h.session_id = ai_agent_chat_title.session_id
      AND NOT EXISTS (
          SELECT 1 FROM ai_agent a WHERE a.id = h.agent_id AND a.user_id = @uid_num
      )
);

DELETE FROM ai_agent_voice_print
WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num);
DELETE FROM ai_agent_chat_history
WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num);

-- 第 2 步：智能体附属配置。先解除映射，再清理本人上传且无人引用的纠错文件。
-- creator 是纠错文件的上传者。共享文件及其词条同时保留，其他人的文件也保留。
DELETE FROM ai_agent_correct_word_mapping
WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num);

DELETE FROM ai_agent_correct_word_item
WHERE file_id IN (
    SELECT f.id FROM ai_agent_correct_word_file f
    WHERE f.creator = @uid_num
      AND NOT EXISTS (
          SELECT 1 FROM ai_agent_correct_word_mapping m WHERE m.file_id = f.id
      )
);
DELETE FROM ai_agent_correct_word_file
WHERE creator = @uid_num
  AND NOT EXISTS (
      SELECT 1 FROM ai_agent_correct_word_mapping m
      WHERE m.file_id = ai_agent_correct_word_file.id
  );

DELETE FROM ai_agent_context_provider
WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num);
DELETE FROM ai_agent_plugin_mapping
WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num);
DELETE FROM ai_agent_tag_relation
WHERE agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num);
DELETE FROM ai_agent_snapshot
WHERE user_id = @uid_num
   OR agent_id IN (SELECT id FROM ai_agent WHERE user_id = @uid_num);

-- 第 3 步：本人私有知识库。团队库和仍被其他智能体挂载的库保留。
-- 文档 dataset_id 对应远端 dataset_id，兼容历史本地 id 写法。
DELETE FROM ai_rag_knowledge_document
WHERE dataset_id IN (
    SELECT d.dataset_id FROM ai_rag_dataset d
    WHERE d.creator = @uid_num AND COALESCE(d.permission, 'me') = 'me'
      AND NOT EXISTS (
          SELECT 1 FROM ai_agent_plugin_mapping m WHERE m.plugin_id = d.id
      )
    UNION
    SELECT d.id FROM ai_rag_dataset d
    WHERE d.creator = @uid_num AND COALESCE(d.permission, 'me') = 'me'
      AND NOT EXISTS (
          SELECT 1 FROM ai_agent_plugin_mapping m WHERE m.plugin_id = d.id
      )
);
DELETE FROM ai_rag_dataset
WHERE creator = @uid_num AND COALESCE(permission, 'me') = 'me'
  AND NOT EXISTS (
      SELECT 1 FROM ai_agent_plugin_mapping m WHERE m.plugin_id = ai_rag_dataset.id
  );

-- 第 4 步：记忆与画像。PowerMem 使用设备标识，不能只匹配账号 ID。
-- 同时覆盖账号 ID、设备主键、MAC 和记忆中的 agent_id，设备/智能体此时仍存在。
DELETE FROM memories
WHERE user_id = @uid
   OR user_id COLLATE utf8mb4_general_ci IN (
       SELECT id FROM ai_device WHERE user_id = @uid_num
       UNION SELECT mac_address FROM ai_device WHERE user_id = @uid_num
   )
   OR agent_id COLLATE utf8mb4_general_ci IN (
       SELECT id FROM ai_agent WHERE user_id = @uid_num
   );
DELETE FROM user_profiles
WHERE user_id = @uid
   OR user_id COLLATE utf8mb4_general_ci IN (
       SELECT id FROM ai_device WHERE user_id = @uid_num
       UNION SELECT mac_address FROM ai_device WHERE user_id = @uid_num
   );

-- 第 5 步：设备、宠物附属数据。包含逻辑删除的历史宠物，不加 deleted_at 过滤。
-- 只删本人设备的通讯录，他人通讯录中 target_mac 指向本人设备的行保留。
DELETE FROM ai_device_address_book
WHERE mac_address COLLATE utf8mb4_general_ci IN (
    SELECT mac_address FROM ai_device WHERE user_id = @uid_num
);
DELETE FROM ai_companion
WHERE user_id = @uid_num
   OR device_id IN (SELECT id FROM ai_device WHERE user_id = @uid_num);
DELETE FROM ai_pet_collection_card
WHERE pet_id IN (SELECT id FROM ai_pet WHERE user_id = @uid_num);
DELETE FROM ai_pet_hatch_action
WHERE pet_id IN (SELECT id FROM ai_pet WHERE user_id = @uid_num);
DELETE FROM ai_image_task
WHERE user_id = @uid_num
   OR pet_id IN (SELECT id FROM ai_pet WHERE user_id = @uid_num);

-- ai_pet_story_state/history 按宠物原型全局共享，禁止按 creator 删除。

-- 第 6 步：NFC 用户关联。保留资产及生产链，清绑定并停用已领取卡，防止再次领取。
DELETE FROM pdc_nfc_claim_record
WHERE user_id = @uid_num
   OR pet_id IN (SELECT id FROM ai_pet WHERE user_id = @uid_num);
UPDATE pdc_nfc_asset
SET claimed_user_id = NULL,
    pet_id = NULL,
    claimed_at = NULL,
    disabled_at = CASE
        WHEN status = 'CLAIMED' THEN COALESCE(disabled_at, NOW(3))
        ELSE disabled_at
    END,
    status = CASE WHEN status = 'CLAIMED' THEN 'DISABLED' ELSE status END,
    version = version + 1,
    update_date = NOW(3)
WHERE claimed_user_id = @uid_num
   OR pet_id IN (SELECT id FROM ai_pet WHERE user_id = @uid_num);

-- 第 7 步：用户活动、星星罐与道具。奖励记录先于其关联流水删除。
DELETE FROM ai_listen_answer WHERE user_id = @uid_num;
DELETE FROM ai_daily_note_opened WHERE user_id = @uid_num;
-- 最新 ai_drawing_session 已无 pet_id，仅按 user_id 清理。
DELETE FROM ai_drawing_session WHERE user_id = @uid_num;
DELETE FROM ai_star_daily_reward
WHERE user_id = @uid_num
   OR star_transaction_id IN (SELECT id FROM ai_star_transaction WHERE user_id = @uid_num);
DELETE FROM ai_star_transaction WHERE user_id = @uid_num;
DELETE FROM ai_star_account WHERE user_id = @uid_num;
DELETE FROM ai_item_consume_log WHERE user_id = @uid_num;
DELETE FROM ai_item_grant_log WHERE user_id = @uid_num;
DELETE FROM ai_user_item WHERE user_id = @uid_num;
DELETE FROM ai_voice_clone WHERE user_id = @uid_num;
DELETE FROM ai_feedback WHERE user_id = @uid_num;

-- 第 8 步：支付、订阅。退款/回调/订阅先于订单删除。
DELETE FROM ai_user_subscription
WHERE user_id = @uid_num
   OR order_id IN (SELECT id FROM ai_payment_order WHERE user_id = @uid_num);
DELETE FROM ai_payment_refund
WHERE order_id IN (SELECT id FROM ai_payment_order WHERE user_id = @uid_num);
DELETE FROM ai_payment_callback_log
WHERE out_trade_no IN (SELECT out_trade_no FROM ai_payment_order WHERE user_id = @uid_num)
   OR transaction_id IN (
       SELECT transaction_id FROM ai_payment_order
       WHERE user_id = @uid_num AND transaction_id IS NOT NULL AND transaction_id <> ''
   );
DELETE FROM ai_payment_order WHERE user_id = @uid_num;

-- 第 9 步：邀请码。仅删本人受邀记录，不回补已消耗的邀请额度。
DELETE FROM ai_invite_usage WHERE invitee_user_id = @uid_num;
-- 本人的码若无人使用可删除，否则保留他人的核销归因，禁用并清除本人归属。
DELETE FROM ai_invite_code
WHERE owner_user_id = @uid_num
  AND NOT EXISTS (
      SELECT 1 FROM ai_invite_usage u WHERE u.code_id = ai_invite_code.id
  );
UPDATE ai_invite_code
SET owner_user_id = NULL,
    status = 0,
    creator = CASE WHEN creator = @uid_num THEN NULL ELSE creator END,
    updater = CASE WHEN updater = @uid_num THEN NULL ELSE updater END,
    update_date = NOW()
WHERE owner_user_id = @uid_num;

-- 第 10 步：主体与登录数据。保留主体至此，避免前述关联子查询失效。
DELETE FROM ai_pet WHERE user_id = @uid_num;
DELETE FROM ai_device WHERE user_id = @uid_num;
DELETE FROM ai_agent WHERE user_id = @uid_num;
DELETE FROM ai_wechat_user WHERE user_id = @uid_num;
DELETE FROM sys_operation_log WHERE user_id = @uid_num;
DELETE FROM sys_user_token WHERE user_id = @uid_num;
DELETE FROM sys_user WHERE id = @uid_num;

-- @section verify
-- 第 11 步：提交前检查。以下所有 remaining 都应为 0。
-- 间接关联已在父表删除前处理，不能在此通过已删除的父表反查来验证。
SELECT 'sys_user' AS tbl, COUNT(*) AS remaining FROM sys_user WHERE id = @uid_num
UNION ALL SELECT 'sys_user_token', COUNT(*) FROM sys_user_token WHERE user_id = @uid_num
UNION ALL SELECT 'sys_operation_log', COUNT(*) FROM sys_operation_log WHERE user_id = @uid_num
UNION ALL SELECT 'ai_wechat_user', COUNT(*) FROM ai_wechat_user WHERE user_id = @uid_num
UNION ALL SELECT 'ai_agent', COUNT(*) FROM ai_agent WHERE user_id = @uid_num
UNION ALL SELECT 'ai_agent_snapshot', COUNT(*) FROM ai_agent_snapshot WHERE user_id = @uid_num
UNION ALL SELECT 'ai_device', COUNT(*) FROM ai_device WHERE user_id = @uid_num
UNION ALL SELECT 'ai_companion', COUNT(*) FROM ai_companion WHERE user_id = @uid_num
UNION ALL SELECT 'ai_pet', COUNT(*) FROM ai_pet WHERE user_id = @uid_num
UNION ALL SELECT 'ai_image_task', COUNT(*) FROM ai_image_task WHERE user_id = @uid_num
UNION ALL SELECT 'ai_listen_answer', COUNT(*) FROM ai_listen_answer WHERE user_id = @uid_num
UNION ALL SELECT 'ai_daily_note_opened', COUNT(*) FROM ai_daily_note_opened WHERE user_id = @uid_num
UNION ALL SELECT 'ai_drawing_session', COUNT(*) FROM ai_drawing_session WHERE user_id = @uid_num
UNION ALL SELECT 'ai_star_daily_reward', COUNT(*) FROM ai_star_daily_reward WHERE user_id = @uid_num
UNION ALL SELECT 'ai_star_transaction', COUNT(*) FROM ai_star_transaction WHERE user_id = @uid_num
UNION ALL SELECT 'ai_star_account', COUNT(*) FROM ai_star_account WHERE user_id = @uid_num
UNION ALL SELECT 'ai_user_item', COUNT(*) FROM ai_user_item WHERE user_id = @uid_num
UNION ALL SELECT 'ai_item_grant_log', COUNT(*) FROM ai_item_grant_log WHERE user_id = @uid_num
UNION ALL SELECT 'ai_item_consume_log', COUNT(*) FROM ai_item_consume_log WHERE user_id = @uid_num
UNION ALL SELECT 'ai_user_subscription', COUNT(*) FROM ai_user_subscription WHERE user_id = @uid_num
UNION ALL SELECT 'ai_payment_order', COUNT(*) FROM ai_payment_order WHERE user_id = @uid_num
UNION ALL SELECT 'ai_voice_clone', COUNT(*) FROM ai_voice_clone WHERE user_id = @uid_num
UNION ALL SELECT 'ai_feedback', COUNT(*) FROM ai_feedback WHERE user_id = @uid_num
UNION ALL SELECT 'ai_invite_usage', COUNT(*) FROM ai_invite_usage WHERE invitee_user_id = @uid_num
UNION ALL SELECT 'ai_invite_code_owner', COUNT(*) FROM ai_invite_code WHERE owner_user_id = @uid_num
UNION ALL SELECT 'pdc_nfc_claim_record', COUNT(*) FROM pdc_nfc_claim_record WHERE user_id = @uid_num
UNION ALL SELECT 'pdc_nfc_asset_owner', COUNT(*) FROM pdc_nfc_asset WHERE claimed_user_id = @uid_num
UNION ALL SELECT 'memories_account_id', COUNT(*) FROM memories WHERE user_id = @uid
UNION ALL SELECT 'user_profiles_account_id', COUNT(*) FROM user_profiles WHERE user_id = @uid;

-- @section retained
-- 共享资源保留清单，有结果不代表清理失败。需要转移所有权时另行处理。
SELECT 'shared_correct_word_file' AS retained, COUNT(*) AS cnt
FROM ai_agent_correct_word_file WHERE creator = @uid_num
UNION ALL
SELECT 'team_or_shared_rag_dataset', COUNT(*) FROM ai_rag_dataset WHERE creator = @uid_num;
