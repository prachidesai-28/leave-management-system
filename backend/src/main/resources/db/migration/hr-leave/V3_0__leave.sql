-- Module: hr.leave (version range V3_x)

CREATE TABLE leave_settings (
    organization_id              UUID PRIMARY KEY REFERENCES organization(id),
    approval_sla_hours           INT           NOT NULL DEFAULT 48,
    large_adjustment_threshold   NUMERIC(7,2)  NOT NULL DEFAULT 5,
    max_document_bytes           INT           NOT NULL DEFAULT 5242880,
    version                      BIGINT        NOT NULL DEFAULT 0
);

CREATE TABLE leave_type (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    code             VARCHAR(10)   NOT NULL,
    name             VARCHAR(100)  NOT NULL,
    description      VARCHAR(500),
    color            VARCHAR(20)   NOT NULL DEFAULT '#6366f1',
    allow_half_day   BOOLEAN       NOT NULL DEFAULT TRUE,
    medical          BOOLEAN       NOT NULL DEFAULT FALSE,
    active           BOOLEAN       NOT NULL DEFAULT TRUE,
    version          BIGINT        NOT NULL DEFAULT 0,
    UNIQUE (organization_id, code)
);

-- Policies are versioned with effective dates; a policy row is never edited after it
-- has been used. Changing a rule creates a new version.
CREATE TABLE leave_policy (
    id                            UUID PRIMARY KEY,
    organization_id               UUID          NOT NULL REFERENCES organization(id),
    leave_type_id                 UUID          NOT NULL REFERENCES leave_type(id),
    version_no                    INT           NOT NULL,
    effective_from                DATE          NOT NULL,
    effective_to                  DATE,
    annual_allocation             NUMERIC(6,2)  NOT NULL CHECK (annual_allocation >= 0),
    accrual_method                VARCHAR(20)   NOT NULL CHECK (accrual_method IN ('UPFRONT','MONTHLY')),
    prorate_on_join               BOOLEAN       NOT NULL DEFAULT TRUE,
    carry_forward_max             NUMERIC(6,2)  NOT NULL DEFAULT 0 CHECK (carry_forward_max >= 0),
    carry_forward_expiry_months   INT           CHECK (carry_forward_expiry_months IS NULL OR carry_forward_expiry_months BETWEEN 1 AND 12),
    reserve_pending               BOOLEAN       NOT NULL DEFAULT TRUE,
    allow_negative                BOOLEAN       NOT NULL DEFAULT FALSE,
    max_consecutive_days          NUMERIC(6,2),
    min_notice_days               INT           NOT NULL DEFAULT 0 CHECK (min_notice_days >= 0),
    document_required_after_days  NUMERIC(6,2),
    allow_cancel_after_approval   BOOLEAN       NOT NULL DEFAULT TRUE,
    count_non_working_days        BOOLEAN       NOT NULL DEFAULT FALSE,
    allow_backdated               BOOLEAN       NOT NULL DEFAULT FALSE,
    notes                         VARCHAR(1000),
    created_at                    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    created_by                    UUID,
    UNIQUE (leave_type_id, version_no),
    CHECK (effective_to IS NULL OR effective_to >= effective_from)
);
CREATE INDEX ix_leave_policy_type_eff ON leave_policy (leave_type_id, effective_from);

CREATE TABLE holiday (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    holiday_date     DATE          NOT NULL,
    name             VARCHAR(150)  NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (organization_id, holiday_date)
);

CREATE TABLE leave_balance (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    employee_id      UUID          NOT NULL REFERENCES employee_profile(id),
    leave_type_id    UUID          NOT NULL REFERENCES leave_type(id),
    balance_year     INT           NOT NULL,
    entitled         NUMERIC(7,2)  NOT NULL DEFAULT 0,
    consumed         NUMERIC(7,2)  NOT NULL DEFAULT 0,
    reserved         NUMERIC(7,2)  NOT NULL DEFAULT 0,
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0,
    UNIQUE (employee_id, leave_type_id, balance_year)
);

-- Append-only ledger. leave_balance holds a cached projection that is updated in the same
-- transaction and can be reconciled against the ledger at any time.
CREATE TABLE leave_balance_transaction (
    id                UUID PRIMARY KEY,
    organization_id   UUID          NOT NULL,
    balance_id        UUID          NOT NULL REFERENCES leave_balance(id),
    tx_type           VARCHAR(30)   NOT NULL CHECK (tx_type IN ('OPENING','ALLOCATION','ACCRUAL','CARRY_FORWARD','EXPIRY','ADJUSTMENT','RESERVATION','RESERVATION_RELEASE','CONSUMPTION','CONSUMPTION_REVERSAL')),
    amount            NUMERIC(7,2)  NOT NULL,
    effective_date    DATE          NOT NULL,
    leave_request_id  UUID,
    reason            VARCHAR(500),
    idempotency_key   VARCHAR(200)  NOT NULL UNIQUE,
    created_by        UUID,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_ledger_balance ON leave_balance_transaction (balance_id, created_at);
CREATE INDEX ix_ledger_request ON leave_balance_transaction (leave_request_id);

CREATE TABLE leave_request (
    id                   UUID PRIMARY KEY,
    organization_id      UUID          NOT NULL REFERENCES organization(id),
    employee_id          UUID          NOT NULL REFERENCES employee_profile(id),
    leave_type_id        UUID          NOT NULL REFERENCES leave_type(id),
    policy_id            UUID          REFERENCES leave_policy(id),
    start_date           DATE          NOT NULL,
    end_date             DATE          NOT NULL,
    start_portion        VARCHAR(20)   NOT NULL CHECK (start_portion IN ('FULL','FIRST_HALF','SECOND_HALF')),
    end_portion          VARCHAR(20)   NOT NULL CHECK (end_portion IN ('FULL','FIRST_HALF','SECOND_HALF')),
    chargeable_days      NUMERIC(6,2)  NOT NULL,
    charge_breakdown     JSONB         NOT NULL DEFAULT '{}'::jsonb,
    reason               VARCHAR(1000),
    status               VARCHAR(20)   NOT NULL CHECK (status IN ('DRAFT','PENDING','APPROVED','REJECTED','CANCELLED')),
    submitted_at         TIMESTAMPTZ,
    decided_at           TIMESTAMPTZ,
    decided_by           UUID,
    decision_comment     VARCHAR(1000),
    cancelled_at         TIMESTAMPTZ,
    cancelled_by         UUID,
    cancellation_reason  VARCHAR(1000),
    idempotency_key      VARCHAR(100),
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version              BIGINT        NOT NULL DEFAULT 0,
    CHECK (end_date >= start_date),
    UNIQUE (employee_id, idempotency_key)
);
CREATE INDEX ix_leave_request_org_status ON leave_request (organization_id, status);
CREATE INDEX ix_leave_request_employee_dates ON leave_request (employee_id, start_date, end_date);
CREATE INDEX ix_leave_request_dates ON leave_request (organization_id, start_date, end_date);

CREATE TABLE approval_decision (
    id                UUID PRIMARY KEY,
    organization_id   UUID          NOT NULL,
    leave_request_id  UUID          NOT NULL REFERENCES leave_request(id),
    actor_user_id     UUID          NOT NULL,
    from_status       VARCHAR(20)   NOT NULL,
    to_status         VARCHAR(20)   NOT NULL,
    comment           VARCHAR(1000),
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_approval_request ON approval_decision (leave_request_id, created_at);

CREATE TABLE leave_document (
    id                UUID PRIMARY KEY,
    organization_id   UUID          NOT NULL,
    leave_request_id  UUID          NOT NULL REFERENCES leave_request(id),
    file_name         VARCHAR(255)  NOT NULL,
    content_type      VARCHAR(100)  NOT NULL,
    size_bytes        BIGINT        NOT NULL,
    sha256            VARCHAR(64)   NOT NULL,
    content           BYTEA         NOT NULL,
    uploaded_by       UUID          NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_leave_document_request ON leave_document (leave_request_id);

CREATE TABLE staffing_rule (
    id                   UUID PRIMARY KEY,
    organization_id      UUID          NOT NULL REFERENCES organization(id),
    department_id        UUID          REFERENCES department(id),
    max_absent_percent   NUMERIC(5,2)  NOT NULL CHECK (max_absent_percent > 0 AND max_absent_percent <= 100),
    min_present          INT           CHECK (min_present IS NULL OR min_present >= 0),
    active               BOOLEAN       NOT NULL DEFAULT TRUE,
    version              BIGINT        NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_staffing_rule_dept ON staffing_rule (organization_id, COALESCE(department_id, '00000000-0000-0000-0000-000000000000'::uuid));

CREATE TABLE leave_exception (
    id                UUID PRIMARY KEY,
    organization_id   UUID          NOT NULL,
    exception_type    VARCHAR(50)   NOT NULL,
    severity          VARCHAR(10)   NOT NULL CHECK (severity IN ('LOW','MEDIUM','HIGH')),
    status            VARCHAR(20)   NOT NULL CHECK (status IN ('OPEN','ACKNOWLEDGED','RESOLVED','DISMISSED')),
    subject_type      VARCHAR(50)   NOT NULL,
    subject_id        VARCHAR(100)  NOT NULL,
    employee_id       UUID,
    title             VARCHAR(300)  NOT NULL,
    reason            VARCHAR(1000) NOT NULL,
    evidence          JSONB         NOT NULL DEFAULT '{}'::jsonb,
    dedupe_key        VARCHAR(250)  NOT NULL UNIQUE,
    detected_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_seen_at      TIMESTAMPTZ   NOT NULL DEFAULT now(),
    resolved_at       TIMESTAMPTZ,
    resolved_by       UUID,
    resolution_note   VARCHAR(1000),
    version           BIGINT        NOT NULL DEFAULT 0
);
CREATE INDEX ix_leave_exception_org_status ON leave_exception (organization_id, status, severity);

CREATE TABLE policy_document (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    title            VARCHAR(200)  NOT NULL,
    version_label    VARCHAR(40)   NOT NULL,
    effective_from   DATE          NOT NULL,
    status           VARCHAR(20)   NOT NULL CHECK (status IN ('DRAFT','PUBLISHED','ARCHIVED')),
    published_at     TIMESTAMPTZ,
    created_by       UUID,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE policy_document_section (
    id           UUID PRIMARY KEY,
    document_id  UUID          NOT NULL REFERENCES policy_document(id) ON DELETE CASCADE,
    ordinal      INT           NOT NULL,
    anchor       VARCHAR(80)   NOT NULL,
    heading      VARCHAR(200)  NOT NULL,
    body         TEXT          NOT NULL,
    UNIQUE (document_id, ordinal)
);
