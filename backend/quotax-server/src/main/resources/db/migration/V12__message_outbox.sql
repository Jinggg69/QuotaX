-- 仅记录新事件的业务编号，投递时按编号读取预警快照，不回填历史预警。
CREATE TABLE message_outbox (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    event_type VARCHAR(40) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INT NOT NULL DEFAULT 0,
    claim_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    due_at TIMESTAMP(6) NULL DEFAULT CURRENT_TIMESTAMP(6),
    last_error VARCHAR(48),
    retry_count INT NOT NULL DEFAULT 0,
    retried_by VARCHAR(255),
    retried_at TIMESTAMP(6),
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    INDEX ix_message_due (due_at, id),
    INDEX ix_message_status (status, created_at, id),
    INDEX ix_message_time (created_at, id),
    CHECK (status IN ('PENDING','PUBLISHING','PUBLISHED','SENDING','SENT','FAILED')),
    CHECK ((status IN ('SENT','FAILED')) = (due_at IS NULL)),
    CHECK ((status IN ('PUBLISHING','PUBLISHED','SENDING')) = (claim_id IS NOT NULL)),
    CHECK (attempts >= 0 AND retry_count >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
