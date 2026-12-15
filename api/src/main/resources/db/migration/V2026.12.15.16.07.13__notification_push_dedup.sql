ALTER TABLE notification
    ADD COLUMN dedup_key VARCHAR(100) NULL AFTER data,
    ADD COLUMN expires_at DATETIME(6) NULL AFTER dedup_key,
    ADD UNIQUE KEY uk_notification_dedup (dedup_key, installation_id),
    ADD KEY idx_notification_created_at (created_at);

ALTER TABLE notification_dispatch
    ADD COLUMN attempt_no INT NOT NULL DEFAULT 1 AFTER notification_id;

UPDATE notification_dispatch d
    JOIN (SELECT id, ROW_NUMBER() OVER (PARTITION BY notification_id ORDER BY id) AS attempt_no
          FROM notification_dispatch) numbered ON numbered.id = d.id
SET d.attempt_no = numbered.attempt_no;

ALTER TABLE notification_dispatch
    ADD UNIQUE KEY uk_notification_dispatch_attempt (notification_id, attempt_no);
