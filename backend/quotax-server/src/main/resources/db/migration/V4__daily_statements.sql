CREATE TABLE daily_statement (
    book_day        DATE PRIMARY KEY,
    status          VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    line_count      BIGINT NOT NULL DEFAULT 0,
    charged_points  BIGINT NOT NULL DEFAULT 0,
    generated_at    TIMESTAMP(6) NOT NULL,
    published_at    TIMESTAMP(6),
    CONSTRAINT ck_daily_statement_status CHECK (status IN ('DRAFT', 'PUBLISHED')),
    CONSTRAINT ck_daily_statement_points CHECK (line_count >= 0 AND charged_points >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE statement_line (
    ledger_id           CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    book_day            DATE NOT NULL,
    app_id              CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id          CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    provider_receipt_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    route_code          VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    input_tokens        BIGINT,
    output_tokens       BIGINT,
    charged_points      BIGINT NOT NULL,
    called_at           TIMESTAMP(6) NOT NULL,
    booked_at           TIMESTAMP(6) NOT NULL,
    CONSTRAINT fk_statement_line_day    FOREIGN KEY (book_day)   REFERENCES daily_statement(book_day),
    CONSTRAINT fk_statement_line_ledger FOREIGN KEY (ledger_id)  REFERENCES quota_ledger(id),
    CONSTRAINT fk_statement_line_call   FOREIGN KEY (request_id) REFERENCES gateway_call(request_id),
    CONSTRAINT ck_statement_line_points CHECK (charged_points >= 0),
    INDEX ix_statement_line_day_app (book_day, app_id),
    INDEX ix_statement_line_day_booked (book_day, booked_at, ledger_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_gateway_call_created ON gateway_call (created_at, request_id);
