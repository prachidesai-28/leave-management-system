-- Multi-level approvals. Each organization configures up to 5 ordered steps; a step can apply only to
-- requests of at least min_days chargeable days. No rows = the original single step (department HR).
CREATE TABLE approval_step (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    step_no          INT           NOT NULL CHECK (step_no BETWEEN 1 AND 5),
    approver         VARCHAR(30)   NOT NULL CHECK (approver IN ('REPORTING_MANAGER', 'DEPARTMENT_HR', 'SUPER_ADMIN')),
    min_days         NUMERIC(6,2)  CHECK (min_days IS NULL OR min_days > 0),
    UNIQUE (organization_id, step_no),
    UNIQUE (organization_id, approver)
);

-- The chain is fixed when a request is submitted, so later configuration changes never move a
-- request that is already waiting. NULL (requests submitted before this release) = DEPARTMENT_HR only.
ALTER TABLE leave_request ADD COLUMN approval_chain VARCHAR(200);
ALTER TABLE leave_request ADD COLUMN approval_step INT NOT NULL DEFAULT 1 CHECK (approval_step BETWEEN 1 AND 5);

-- Out-of-office delegation: the delegate may decide whatever the delegator may decide, between the dates.
CREATE TABLE approval_delegation (
    id                 UUID PRIMARY KEY,
    organization_id    UUID          NOT NULL REFERENCES organization(id),
    delegator_user_id  UUID          NOT NULL REFERENCES app_user(id),
    delegate_user_id   UUID          NOT NULL REFERENCES app_user(id),
    start_date         DATE          NOT NULL,
    end_date           DATE          NOT NULL,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    revoked_at         TIMESTAMPTZ,
    CHECK (end_date >= start_date),
    CHECK (delegator_user_id <> delegate_user_id)
);
CREATE INDEX ix_delegation_delegate ON approval_delegation (organization_id, delegate_user_id) WHERE revoked_at IS NULL;
CREATE INDEX ix_delegation_delegator ON approval_delegation (organization_id, delegator_user_id) WHERE revoked_at IS NULL;
