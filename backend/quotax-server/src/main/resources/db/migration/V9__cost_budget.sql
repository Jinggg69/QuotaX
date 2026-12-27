-- 预算从设置当天生效，保留每个历史版本以追溯提醒依据。版本零仅用于初始化及串行化写入。
CREATE TABLE cost_budget (
    version INT PRIMARY KEY,
    effective_day DATE NOT NULL,
    daily_cny DECIMAL(38,12) NOT NULL,
    warning_percent INT NOT NULL,
    enabled BOOLEAN NOT NULL,
    operator_name VARCHAR(255) NOT NULL,
    updated_at TIMESTAMP(6) NOT NULL,
    INDEX ix_budget_day (effective_day, version),
    CHECK ((version = 0 AND enabled = FALSE) OR (version > 0 AND daily_cny > 0)),
    CHECK (warning_percent BETWEEN 1 AND 99)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO cost_budget VALUES (0, '1970-01-01', 0, 80, FALSE, 'system', CURRENT_TIMESTAMP(6));

CREATE TABLE cost_alert (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    cost_day DATE NOT NULL,
    budget_version INT NOT NULL,
    basis VARCHAR(16) NOT NULL,
    alert_level VARCHAR(16) NOT NULL,
    threshold_percent INT NOT NULL,
    amount DECIMAL(48,12) NOT NULL,
    bill_version INT,
    triggered_at TIMESTAMP(6) NOT NULL,
    acknowledged_by VARCHAR(255),
    acknowledged_at TIMESTAMP(6),
    FOREIGN KEY (budget_version) REFERENCES cost_budget(version),
    FOREIGN KEY (cost_day, bill_version) REFERENCES provider_bill(bill_day, version),
    UNIQUE KEY uq_budget_alert (cost_day, budget_version, basis, alert_level),
    INDEX ix_alert_unread (acknowledged_at, triggered_at, id),
    INDEX ix_alert_time (triggered_at, id),
    CHECK ((basis = 'ESTIMATED' AND bill_version IS NULL)
        OR (basis = 'CONFIRMED' AND bill_version IS NOT NULL)),
    CHECK ((alert_level = 'WARNING' AND threshold_percent BETWEEN 1 AND 99)
        OR (alert_level = 'LIMIT' AND threshold_percent = 100)),
    CHECK ((acknowledged_by IS NULL) = (acknowledged_at IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
