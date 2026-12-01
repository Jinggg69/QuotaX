CREATE TABLE quota_ledger (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    account_id TINYINT NOT NULL,
    app_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    reference_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    action VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    operator_name VARCHAR(255),
    reason VARCHAR(255),
    grant_points BIGINT,
    before_available BIGINT NOT NULL,
    before_held BIGINT NOT NULL,
    before_version BIGINT NOT NULL,
    after_available BIGINT NOT NULL,
    after_held BIGINT NOT NULL,
    after_version BIGINT NOT NULL,
    charged_points BIGINT NOT NULL,
    booked_at TIMESTAMP(6) NOT NULL,
    book_day DATE NOT NULL,
    CONSTRAINT fk_quota_ledger_account FOREIGN KEY (account_id) REFERENCES quota_account(id),
    CONSTRAINT fk_quota_ledger_app FOREIGN KEY (app_id) REFERENCES application(id),
    CONSTRAINT uq_quota_ledger_reference UNIQUE (account_id, action, reference_id),
    CONSTRAINT ck_quota_ledger_grant CHECK (
        action <> 'GRANT' OR (
            app_id IS NULL AND operator_name IS NOT NULL AND reason IS NOT NULL
            AND grant_points IS NOT NULL AND grant_points > 0 AND charged_points = 0
        )
    ),
    INDEX ix_quota_ledger_booked (account_id, booked_at, id),
    INDEX ix_quota_ledger_day (account_id, book_day, booked_at, id),
    INDEX ix_quota_ledger_app (account_id, app_id, booked_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
