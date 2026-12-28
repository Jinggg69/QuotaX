-- 已有版本均为共享预算。版本号在所有范围内唯一，原预警的版本外键和去重键保持有效。
ALTER TABLE cost_budget
    ADD COLUMN app_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD CONSTRAINT fk_cost_budget_application FOREIGN KEY (app_id) REFERENCES application(id),
    ADD INDEX ix_budget_app_day (app_id, effective_day, version),
    ADD INDEX ix_budget_app_version (app_id, version),
    ADD CONSTRAINT ck_cost_budget_lock_scope CHECK (version <> 0 OR app_id IS NULL);
