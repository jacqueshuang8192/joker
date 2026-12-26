-- 选中业务库后执行只读检查，返回缺少的表和字段。
-- 分表按游戏服使用的 0 至 9 后缀逐一核对。
-- 空库验收设置 @joker_exact_schema=1 时，也报告不在清单内的表。已有业务库可保留自定义表。
SELECT IF(MAX(required_table)=1, table_name, CONCAT('意外的表 ', table_name)) AS table_difference
FROM (
  SELECT expected.table_name, 1 AS required_table FROM (
  SELECT 'bullfight_gameinfo' AS table_name
  UNION ALL
  SELECT 'joker_douniu_room_password' AS table_name
  UNION ALL
  SELECT 'joker_douniu_settlement'
  UNION ALL SELECT 'joker_douniu_side_ledger'
  UNION ALL SELECT 'joker_douniu_club_bill'
  UNION ALL SELECT 'joker_douniu_club_debit'
  UNION ALL SELECT 'joker_douniu_side_hold'
  UNION ALL SELECT 'joker_chip_purchase'
  UNION ALL SELECT 'joker_chip_redemption'
  UNION ALL SELECT 'joker_friend_replay'
  UNION ALL SELECT 'joker_friend_round_score'
  UNION ALL SELECT 'joker_hundred_room'
  UNION ALL SELECT 'joker_hundred_banker'
  UNION ALL SELECT 'joker_hundred_round'
  UNION ALL SELECT 'joker_hundred_order'
  UNION ALL SELECT 'joker_friend_table'
  UNION ALL SELECT 'joker_friend_seat'
  UNION ALL SELECT 'joker_table_charge'
  UNION ALL SELECT 'joker_player_cache_sync'
  UNION ALL SELECT 'joker_channel'
  UNION ALL SELECT 'joker_phone_challenge'
  UNION ALL SELECT 'joker_wechat_account'
  UNION ALL SELECT 'joker_wechat_config'
  UNION ALL SELECT 'joker_wechat_relay_flow'
  UNION ALL SELECT 'joker_ops_role'
  UNION ALL SELECT 'joker_ops_account'
  UNION ALL SELECT 'joker_ops_article'
  UNION ALL SELECT 'joker_ops_article_channel'
  UNION ALL SELECT 'joker_ops_card_issue'
  UNION ALL SELECT 'joker_ops_card_policy'
  UNION ALL SELECT 'joker_ops_order_edit'
  UNION ALL SELECT 'joker_hall_share'
  UNION ALL SELECT 'ims_tpnode'
  UNION ALL SELECT 'ims_tprole'
  UNION ALL SELECT 't_activity_history'
  UNION ALL SELECT 't_default_photo'
  UNION ALL SELECT 't_game_level_card'
  UNION ALL SELECT 't_game_message'
  UNION ALL SELECT 't_game_server'
  UNION ALL SELECT 't_limit_game'
  UNION ALL SELECT 't_login_history'
  UNION ALL SELECT 't_memdata_server'
  UNION ALL SELECT 't_robot_info'
  UNION ALL SELECT 't_user_card_change'
  UNION ALL SELECT 'joker_ops_audit'
  UNION ALL SELECT 'joker_ops_case'
  UNION ALL SELECT 'joker_ops_case_event'
  UNION ALL SELECT 'joker_support_config'
  UNION ALL SELECT 'joker_support_quick_reply'
  UNION ALL SELECT 'joker_support_session'
  UNION ALL SELECT 'joker_support_message'
  UNION ALL SELECT 'joker_ops_duty_follow'
  UNION ALL SELECT 'joker_recon_batch'
  UNION ALL SELECT 'joker_recon_item'
  UNION ALL SELECT 'joker_agent_report_cursor'
  UNION ALL SELECT 'joker_agent_report_day'
  UNION ALL SELECT 'joker_agent_report_detail'
  UNION ALL SELECT 'joker_agent_report_total'
  UNION ALL SELECT 'joker_agent_settlement'
  UNION ALL SELECT 'joker_hall_receipt'
  UNION ALL SELECT 'repository_access_record'
  UNION ALL SELECT 'joker_award_pool'
  UNION ALL SELECT 'joker_award_pool_entry'
  UNION ALL SELECT 'joker_club_distribution'
  UNION ALL SELECT 'joker_club_vault_receipt'
  UNION ALL SELECT 'joker_registration_assets'
  UNION ALL SELECT 'joker_agent_registration'
  UNION ALL SELECT 'joker_room_owner_rebate_policy'
  UNION ALL SELECT 't_username_credential'
  UNION ALL
  SELECT 'ims_msg' AS table_name
  UNION ALL
  SELECT 'ims_tpagentgoldreport' AS table_name
  UNION ALL
  SELECT 'ims_tpcard' AS table_name
  UNION ALL
  SELECT 'ims_tpcommissions' AS table_name
  UNION ALL
  SELECT 'ims_tpcomplaint' AS table_name
  UNION ALL
  SELECT 'ims_tpgold' AS table_name
  UNION ALL
  SELECT 'ims_tpgoods' AS table_name
  UNION ALL
  SELECT 'ims_tporders' AS table_name
  UNION ALL
  SELECT 'ims_tpplayergoldreport' AS table_name
  UNION ALL
  SELECT 'ims_tpuser' AS table_name
  UNION ALL
  SELECT 't_account_charge' AS table_name
  UNION ALL
  SELECT 't_activity' AS table_name
  UNION ALL
  SELECT 't_activity_user' AS table_name
  UNION ALL
  SELECT 't_advert' AS table_name
  UNION ALL
  SELECT 't_agent_id' AS table_name
  UNION ALL
  SELECT 't_announcement' AS table_name
  UNION ALL
  SELECT 't_biqi_cardid' AS table_name
  UNION ALL
  SELECT 't_charge_pool' AS table_name
  UNION ALL
  SELECT 't_city' AS table_name
  UNION ALL
  SELECT 't_clu_repository_handle_history' AS table_name
  UNION ALL
  SELECT 't_clucoins_handle_history' AS table_name
  UNION ALL
  SELECT 't_config' AS table_name
  UNION ALL
  SELECT 't_fortune_record' AS table_name
  UNION ALL
  SELECT 't_free_game_activity' AS table_name
  UNION ALL
  SELECT 't_free_game_result' AS table_name
  UNION ALL
  SELECT 't_free_game_round' AS table_name
  UNION ALL
  SELECT 't_free_game_singleresult' AS table_name
  UNION ALL
  SELECT 't_free_game_total' AS table_name
  UNION ALL
  SELECT 't_free_game_totalranking' AS table_name
  UNION ALL
  SELECT 't_game' AS table_name
  UNION ALL
  SELECT 't_game_config' AS table_name
  UNION ALL
  SELECT 't_game_province' AS table_name
  UNION ALL
  SELECT 't_game_type' AS table_name
  UNION ALL
  SELECT 't_game_type_game' AS table_name
  UNION ALL
  SELECT 't_game_type_gold' AS table_name
  UNION ALL
  SELECT 't_gift_room_card' AS table_name
  UNION ALL
  SELECT 't_goods' AS table_name
  UNION ALL
  SELECT 't_group_choushui_history' AS table_name
  UNION ALL
  SELECT 't_group_game' AS table_name
  UNION ALL
  SELECT 't_group_gameconfig' AS table_name
  UNION ALL
  SELECT 't_group_notice' AS table_name
  UNION ALL
  SELECT 't_group_player' AS table_name
  UNION ALL
  SELECT 't_group_union' AS table_name
  UNION ALL
  SELECT 't_group_union_member' AS table_name
  UNION ALL
  SELECT 't_group_xiaohao_day_history' AS table_name
  UNION ALL
  SELECT 't_group_xiaohao_history' AS table_name
  UNION ALL
  SELECT 't_group_zhanji' AS table_name
  UNION ALL
  SELECT 't_level_fenchang' AS table_name
  UNION ALL
  SELECT 't_msg_playergroup' AS table_name
  UNION ALL
  SELECT 't_player' AS table_name
  UNION ALL
  SELECT 't_player_group' AS table_name
  UNION ALL
  SELECT 't_player_sharegift_record' AS table_name
  UNION ALL
  SELECT 't_province' AS table_name
  UNION ALL
  SELECT 't_province_agent' AS table_name
  UNION ALL
  SELECT 't_record' AS table_name
  UNION ALL
  SELECT 't_robot_send_record' AS table_name
  UNION ALL
  SELECT 't_rongcloud_server' AS table_name
  UNION ALL
  SELECT 't_sec_operator' AS table_name
  UNION ALL
  SELECT 't_sec_user' AS table_name
  UNION ALL
  SELECT 't_service_information' AS table_name
  UNION ALL
  SELECT 't_task' AS table_name
  UNION ALL
  SELECT 't_test_config' AS table_name
  UNION ALL
  SELECT 't_town' AS table_name
  UNION ALL
  SELECT 't_user' AS table_name
  UNION ALL
  SELECT 't_version' AS table_name
  UNION ALL
  SELECT 'landlord_score_section' AS table_name
  UNION ALL
  SELECT 't_ad' AS table_name
  UNION ALL
  SELECT 't_chip_select' AS table_name
  UNION ALL
  SELECT 't_exchange_history' AS table_name
  UNION ALL
  SELECT 't_feedback' AS table_name
  UNION ALL
  SELECT 't_fortune_address' AS table_name
  UNION ALL
  SELECT 't_gift_point' AS table_name
  UNION ALL
  SELECT 't_goods_category' AS table_name
  UNION ALL
  SELECT 't_rechargeticheng_flow' AS table_name
  UNION ALL
  SELECT 't_role_res' AS table_name
  UNION ALL
  SELECT 't_sec_resource' AS table_name
  UNION ALL
  SELECT 't_sec_role' AS table_name
  UNION ALL
  SELECT 't_user_goods_buy_record' AS table_name
  UNION ALL
  SELECT 't_yaoqing_bangding' AS table_name
  UNION ALL
  SELECT CONCAT(families.prefix, digits.n)
  FROM (
    SELECT 'bullfight_gameinfo' AS prefix
    UNION ALL SELECT 'ims_tpmoney' AS prefix
    UNION ALL SELECT 'player_result_activityid' AS prefix
    UNION ALL SELECT 'player_round_activityid' AS prefix
    UNION ALL SELECT 't_player_task' AS prefix
    UNION ALL SELECT 't_point_change_record' AS prefix
    UNION ALL SELECT 't_waiweiorder_history' AS prefix
  ) AS families
  CROSS JOIN (
    SELECT 0 AS n UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
    UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9
  ) AS digits
  ) AS expected
  UNION ALL
  SELECT LOWER(table_name), 0 FROM information_schema.tables
  WHERE table_schema=DATABASE() AND table_name <> 'flyway_schema_history'
) AS inventory
GROUP BY table_name
HAVING MIN(required_table)=1 OR (MAX(required_table)=0 AND COALESCE(@joker_exact_schema,0)=1)
ORDER BY table_name;

-- 核对 1Panel 运行时依赖的筹码、分销和返利字段，兼容 MySQL 5.7。
SELECT CONCAT(expected.table_name, '.', expected.column_name) AS missing_column
FROM (
  SELECT 't_activity_user' AS table_name, 'bring_chip' AS column_name
  UNION ALL SELECT 't_announcement', 'rich_content'
  UNION ALL SELECT 't_activity_user', 'present_chip'
  UNION ALL SELECT 'ims_tpcard', 'joker_order_id'
  UNION ALL SELECT 't_exchange_history', 'fulfilled_by'
  UNION ALL SELECT 't_exchange_history', 'fulfilled_at'
  UNION ALL SELECT 'joker_ops_account', 'operator_key'
  UNION ALL SELECT 'joker_ops_card_policy', 'threshold_cards'
  UNION ALL SELECT 'joker_ops_card_issue', 'review_state'
  UNION ALL SELECT 'joker_ops_card_issue', 'applicant_key'
  UNION ALL SELECT 'joker_ops_card_issue', 'reviewer_key'
  UNION ALL SELECT 'joker_ops_duty_follow', 'owner_id'
  UNION ALL SELECT 'joker_ops_duty_follow', 'revision'
  UNION ALL SELECT 'joker_ops_case', 'assignee'
  UNION ALL SELECT 'joker_ops_case', 'source_kind'
  UNION ALL SELECT 'joker_ops_case', 'source_id'
  UNION ALL SELECT 'joker_ops_case', 'title'
  UNION ALL SELECT 'joker_ops_case', 'contact'
  UNION ALL SELECT 'joker_ops_case', 'player_unread'
  UNION ALL SELECT 'joker_ops_case', 'staff_unread'
  UNION ALL SELECT 'joker_ops_case', 'last_activity_at'
  UNION ALL SELECT 'joker_ops_case', 'request_id'
  UNION ALL SELECT 'joker_ops_case_event', 'visible_to_player'
  UNION ALL SELECT 'joker_support_config', 'quick_questions'
  UNION ALL SELECT 'joker_support_quick_reply', 'content'
  UNION ALL SELECT 'joker_support_session', 'unread_for_staff'
  UNION ALL SELECT 'joker_support_message', 'client_msg_id'
  UNION ALL SELECT 'joker_friend_table', 'created_ms'
  UNION ALL SELECT 'joker_friend_replay', 'archived_at'
  UNION ALL SELECT 'joker_chip_purchase', 'rebate_gold'
  UNION ALL SELECT 'joker_chip_redemption', 'redeemed_chips'
  UNION ALL SELECT 'joker_agent_settlement', 'settle_kind'
  UNION ALL SELECT 'ims_tpuser', 'settled_commission_cents'
  UNION ALL SELECT 'joker_room_owner_rebate_policy', 'rate_percent'
) AS expected
LEFT JOIN information_schema.columns AS actual ON actual.table_schema = DATABASE()
  AND actual.table_name = expected.table_name AND actual.column_name = expected.column_name
WHERE actual.column_name IS NULL;
