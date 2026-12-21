-- 同一模型的下一版本自动结束上一版本的有效期，生效日期按上海时间解释。
CREATE TABLE model_price (
    provider_type VARCHAR(32) NOT NULL,
    model_name VARCHAR(128) NOT NULL,
    currency CHAR(3) NOT NULL,
    effective_date DATE NOT NULL,
    off_hit DECIMAL(12,6) NOT NULL,
    off_miss DECIMAL(12,6) NOT NULL,
    off_output DECIMAL(12,6) NOT NULL,
    peak_hit DECIMAL(12,6) NOT NULL,
    peak_miss DECIMAL(12,6) NOT NULL,
    peak_output DECIMAL(12,6) NOT NULL,
    source VARCHAR(128) NOT NULL,
    PRIMARY KEY (provider_type, model_name, currency, effective_date),
    CONSTRAINT ck_model_price CHECK (off_hit >= 0 AND off_miss >= 0 AND off_output >= 0
        AND peak_hit >= 0 AND peak_miss >= 0 AND peak_output >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 按核价日建立首个本地版本，不推断历史价格。
INSERT INTO model_price VALUES
('deepseek','deepseek-flash','CNY','2026-12-21',0.02,1,4,0.04,2,8,'DeepSeek 官网'),
('deepseek','deepseek-v4-pro','CNY','2026-12-21',0.15,4.5,13.5,0.30,9,27,'DeepSeek 官网');

CREATE TABLE model_cost (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
    cache_hit BIGINT,
    cache_miss BIGINT,
    generated_at TIMESTAMP(6),
    price_version DATE,
    period_name VARCHAR(16),
    hit_price DECIMAL(12,6),
    miss_price DECIMAL(12,6),
    output_price DECIMAL(12,6),
    source VARCHAR(128),
    amount DECIMAL(38,12),
    CONSTRAINT fk_model_cost_request FOREIGN KEY (request_id) REFERENCES gateway_call(request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE INDEX ix_gateway_cost_day ON gateway_call (provider_type, created_at, request_id);
