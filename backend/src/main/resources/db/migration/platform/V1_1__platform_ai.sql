-- Module: platform.ai

CREATE TABLE ai_configuration (
    organization_id              UUID PRIMARY KEY REFERENCES organization(id),
    provider                     VARCHAR(30)  NOT NULL DEFAULT 'NONE' CHECK (provider IN ('NONE','ANTHROPIC')),
    model                        VARCHAR(100) NOT NULL DEFAULT 'claude-sonnet-5-5',
    api_key_ciphertext           TEXT,
    enabled                      BOOLEAN      NOT NULL DEFAULT TRUE,
    features                     JSONB        NOT NULL DEFAULT '{}'::jsonb,
    max_output_tokens            INT          NOT NULL DEFAULT 1024,
    daily_token_budget           INT          NOT NULL DEFAULT 200000,
    requests_per_minute_per_user INT          NOT NULL DEFAULT 10,
    timeout_ms                   INT          NOT NULL DEFAULT 20000,
    allow_employee_data_to_provider BOOLEAN   NOT NULL DEFAULT FALSE,
    conversation_retention_days  INT          NOT NULL DEFAULT 30,
    updated_at                   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by                   UUID,
    version                      BIGINT       NOT NULL DEFAULT 0
);

-- Usage metadata only: prompts and responses are deliberately NOT stored here.
CREATE TABLE ai_usage_record (
    id               UUID PRIMARY KEY,
    organization_id  UUID         NOT NULL,
    user_id          UUID         NOT NULL,
    feature          VARCHAR(50)  NOT NULL,
    provider         VARCHAR(30)  NOT NULL,
    model            VARCHAR(100),
    input_tokens     INT          NOT NULL DEFAULT 0,
    output_tokens    INT          NOT NULL DEFAULT 0,
    latency_ms       INT          NOT NULL DEFAULT 0,
    status           VARCHAR(20)  NOT NULL,
    tools_used       VARCHAR(500),
    error_code       VARCHAR(60),
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_ai_usage_org_time ON ai_usage_record (organization_id, created_at DESC);
CREATE INDEX ix_ai_usage_user_time ON ai_usage_record (user_id, created_at DESC);

CREATE TABLE ai_action_proposal (
    id                          UUID PRIMARY KEY,
    organization_id             UUID          NOT NULL,
    proposed_by                 UUID          NOT NULL,
    action_type                 VARCHAR(60)   NOT NULL,
    title                       VARCHAR(300)  NOT NULL,
    payload                     JSONB         NOT NULL,
    preview                     JSONB         NOT NULL,
    affected_count              INT           NOT NULL DEFAULT 0,
    requires_bulk_confirmation  BOOLEAN       NOT NULL DEFAULT FALSE,
    required_permission         VARCHAR(100)  NOT NULL,
    status                      VARCHAR(20)   NOT NULL CHECK (status IN ('PROPOSED','EXECUTED','REJECTED','FAILED','EXPIRED')),
    created_at                  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    expires_at                  TIMESTAMPTZ   NOT NULL,
    decided_by                  UUID,
    decided_at                  TIMESTAMPTZ,
    result                      JSONB,
    error                       VARCHAR(1000),
    version                     BIGINT        NOT NULL DEFAULT 0
);
CREATE INDEX ix_ai_action_org_status ON ai_action_proposal (organization_id, status, created_at DESC);

CREATE TABLE ai_conversation (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL,
    user_id          UUID          NOT NULL,
    title            VARCHAR(200)  NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_ai_conversation_user ON ai_conversation (user_id, updated_at DESC);

CREATE TABLE ai_message (
    id               UUID PRIMARY KEY,
    conversation_id  UUID          NOT NULL REFERENCES ai_conversation(id) ON DELETE CASCADE,
    role             VARCHAR(20)   NOT NULL CHECK (role IN ('USER','ASSISTANT')),
    content          TEXT          NOT NULL,
    response_json    JSONB,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_ai_message_conv ON ai_message (conversation_id, created_at);

CREATE TABLE ai_briefing_subscription (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL,
    user_id          UUID          NOT NULL UNIQUE,
    frequency        VARCHAR(10)   NOT NULL CHECK (frequency IN ('DAILY','WEEKLY')),
    scope            VARCHAR(10)   NOT NULL CHECK (scope IN ('TEAM','ORG')),
    enabled          BOOLEAN       NOT NULL DEFAULT TRUE,
    last_period_key  VARCHAR(40),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);
