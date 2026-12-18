-- 仅对仍在孵化的蛋按动作提交顺序重算。一次性任务不占当天两次日常加速名额。
WITH rewards AS (
    SELECT a.id, a.pet_id,
           CASE
               WHEN a.action_type = 'NICKNAME' THEN 720
               WHEN a.action_type = 'DOODLE' THEN 360
               WHEN a.action_type IN ('CUDDLE', 'WISH', 'LESSON')
                    AND SUM(a.action_type IN ('CUDDLE', 'WISH', 'LESSON'))
                    OVER (PARTITION BY a.pet_id, a.action_date ORDER BY a.id) <= 2 THEN 420
               ELSE 0
           END AS minutes_earned
    FROM ai_pet_hatch_action a
    JOIN ai_pet p ON p.id = a.pet_id
    WHERE p.hatch_status = 'EGG' AND p.deleted_at = 0
), totals AS (
    SELECT id, minutes_earned,
           SUM(minutes_earned) OVER (PARTITION BY pet_id ORDER BY id) AS running_minutes
    FROM rewards
)
UPDATE ai_pet_hatch_action a
JOIN totals t ON t.id = a.id
SET a.accelerated_minutes = GREATEST(0, t.minutes_earned - GREATEST(0, t.running_minutes - 3600));

-- 保留领养起点，未做任务的蛋也统一使用 120 小时基线。
UPDATE ai_pet p
LEFT JOIN (
    SELECT a.pet_id, SUM(a.accelerated_minutes) AS minutes_earned
    FROM ai_pet_hatch_action a
    JOIN ai_pet egg ON egg.id = a.pet_id
    WHERE egg.hatch_status = 'EGG' AND egg.deleted_at = 0
    GROUP BY a.pet_id
) t ON t.pet_id = p.id
SET p.hatch_start_time = COALESCE(p.hatch_start_time, p.create_date, NOW()),
    p.accelerated_minutes = COALESCE(t.minutes_earned, 0),
    p.expected_hatch_time = TIMESTAMPADD(MINUTE, 7200 - COALESCE(t.minutes_earned, 0),
                                         COALESCE(p.hatch_start_time, p.create_date, NOW()))
WHERE p.hatch_status = 'EGG' AND p.deleted_at = 0;
