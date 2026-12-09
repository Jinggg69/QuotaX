CREATE TABLE gateway_call (
    request_id              CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    app_id                  CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    idempotency_key         VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin NOT NULL,
    route_code              VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_fingerprint     CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,

    pricing_version         VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    pricing_mode            VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    fixed_points            BIGINT NOT NULL DEFAULT 0,
    points_per_input_token  BIGINT NOT NULL DEFAULT 0,
    points_per_output_token BIGINT NOT NULL DEFAULT 0,

    reserved_points         BIGINT NOT NULL,
    charged_points          BIGINT,
    calculated_points       BIGINT,
    input_tokens            BIGINT,
    output_tokens           BIGINT,

    provider_request_id     CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status                  VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reserve_ledger_id       CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    settlement_ledger_id    CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    result_text             TEXT,
    reason                  VARCHAR(255),

    created_at              TIMESTAMP(6) NOT NULL,
    updated_at              TIMESTAMP(6) NOT NULL,
    next_check_at           TIMESTAMP(6),
    settled_at              TIMESTAMP(6),

    CONSTRAINT fk_gateway_call_app FOREIGN KEY (app_id) REFERENCES application(id),
    CONSTRAINT uq_gateway_call_idempotency UNIQUE (app_id, idempotency_key),
    CONSTRAINT uq_gateway_call_provider_req UNIQUE (provider_request_id),
    CONSTRAINT ck_gateway_call_points CHECK (
        reserved_points >= 0
        AND (charged_points IS NULL OR charged_points >= 0)
        AND (calculated_points IS NULL OR calculated_points >= 0)
    ),
    INDEX ix_gateway_call_app_created (app_id, created_at, request_id),
    INDEX ix_gateway_call_recovery (status, next_check_at, request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE provider_receipt (
    id                  CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    provider_request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id          CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    outcome             VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    input_tokens        BIGINT,
    output_tokens       BIGINT,
    result_text         TEXT,
    reason              VARCHAR(255),
    received_at         TIMESTAMP(6) NOT NULL,

    CONSTRAINT fk_provider_receipt_call FOREIGN KEY (request_id) REFERENCES gateway_call(request_id),
    CONSTRAINT uq_provider_receipt_req UNIQUE (provider_request_id),
    INDEX ix_provider_receipt_request (request_id, received_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
