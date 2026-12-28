-- 已读仅表示看过预警，只有提交处置说明才算处理完成。
ALTER TABLE cost_alert
    ADD COLUMN resolved_by VARCHAR(255),
    ADD COLUMN resolved_at TIMESTAMP(6),
    ADD COLUMN resolution_note VARCHAR(500),
    ADD INDEX ix_alert_unresolved (resolved_at, triggered_at, id),
    ADD CONSTRAINT ck_cost_alert_resolution CHECK (
        (resolved_by IS NULL AND resolved_at IS NULL AND resolution_note IS NULL)
        OR (resolved_by IS NOT NULL AND resolved_at IS NOT NULL AND resolution_note IS NOT NULL
            AND CHAR_LENGTH(TRIM(resolution_note)) > 0 AND acknowledged_at IS NOT NULL)
    );

-- 仅为新建估算预警保留触发时的聚合数据。确认费用可从预警绑定的原账单版本读取。
CREATE TABLE cost_alert_source (
    alert_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    dimension VARCHAR(16) NOT NULL,
    rank_no INT NOT NULL,
    group_key VARCHAR(128),
    display_name VARCHAR(128),
    calls BIGINT NOT NULL,
    amount DECIMAL(48,12) NOT NULL,
    PRIMARY KEY (alert_id, dimension, rank_no),
    FOREIGN KEY (alert_id) REFERENCES cost_alert(id),
    CHECK (dimension IN ('APPLICATION', 'MODEL')),
    CHECK (rank_no > 0 AND calls > 0 AND amount >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
