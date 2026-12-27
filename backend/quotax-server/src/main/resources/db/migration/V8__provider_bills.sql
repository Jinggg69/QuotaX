-- 当前部署共用一个 DeepSeek 账号，以上海调用日串行化导入、复核及更正。
CREATE TABLE provider_bill_day (
    bill_day DATE PRIMARY KEY,
    current_version INT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE provider_bill (
    bill_day DATE NOT NULL,
    version INT NOT NULL,
    operation VARCHAR(16) NOT NULL,
    operator_name VARCHAR(255) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (bill_day, version),
    FOREIGN KEY (bill_day) REFERENCES provider_bill_day(bill_day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 缺少一侧时保留 NULL，禁止将缺失金额解释为零元。
CREATE TABLE provider_bill_line (
    bill_day DATE NOT NULL,
    version INT NOT NULL,
    model_name VARCHAR(128) COLLATE utf8mb4_0900_bin NOT NULL,
    billed_cny DECIMAL(38,12),
    billed_input DECIMAL(30,0),
    billed_output DECIMAL(30,0),
    settled BIGINT NOT NULL,
    pending BIGINT NOT NULL,
    incomplete BIGINT NOT NULL,
    estimated_cny DECIMAL(48,12),
    local_input DECIMAL(40,0),
    local_output DECIMAL(40,0),
    reviewed_by VARCHAR(255),
    reason VARCHAR(500),
    reviewed_at TIMESTAMP(6),
    PRIMARY KEY (bill_day, version, model_name),
    FOREIGN KEY (bill_day, version) REFERENCES provider_bill(bill_day, version),
    CHECK ((billed_cny IS NULL AND billed_input IS NULL AND billed_output IS NULL)
        OR (billed_cny IS NOT NULL AND billed_input IS NOT NULL AND billed_output IS NOT NULL
            AND billed_cny >= 0 AND billed_input >= 0 AND billed_output >= 0)),
    CHECK ((reviewed_by IS NULL AND reason IS NULL AND reviewed_at IS NULL)
        OR (reviewed_by IS NOT NULL AND reason IS NOT NULL AND reviewed_at IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
