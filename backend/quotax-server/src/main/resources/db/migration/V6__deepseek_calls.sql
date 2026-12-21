ALTER TABLE gateway_call
    ADD COLUMN provider_type VARCHAR(32) NOT NULL DEFAULT 'mock',
    ADD COLUMN model_name VARCHAR(128),
    ADD COLUMN upstream_response_id VARCHAR(128),
    ADD COLUMN upstream_model VARCHAR(128),
    ADD COLUMN finish_reason VARCHAR(128),
    ADD COLUMN latency_ms BIGINT;

ALTER TABLE reconciliation_action
    DROP CHECK ck_recon_action_type,
    ADD CONSTRAINT ck_recon_action_type_v6 CHECK (
        action_type IN ('RECHECK', 'APPROVE_CAP', 'REBUILD_DRAFT', 'CONFIRM_FREE', 'CONFIRM_USAGE')
    );
