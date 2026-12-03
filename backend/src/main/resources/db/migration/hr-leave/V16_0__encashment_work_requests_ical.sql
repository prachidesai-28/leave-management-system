-- Leave encashment: an employee converts unused days of an encashable leave type into pay.
-- HR approves; approval debits the balance with an ENCASHMENT ledger entry that payroll exports.
ALTER TABLE leave_type ADD COLUMN encashable BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE leave_type ADD COLUMN encash_max_days NUMERIC(5,1) CHECK (encash_max_days IS NULL OR encash_max_days > 0);
ALTER TABLE leave_type ADD COLUMN encash_min_balance NUMERIC(5,1) NOT NULL DEFAULT 0 CHECK (encash_min_balance >= 0);

ALTER TABLE leave_balance_transaction DROP CONSTRAINT IF EXISTS leave_balance_transaction_tx_type_check;
ALTER TABLE leave_balance_transaction ADD CONSTRAINT leave_balance_transaction_tx_type_check CHECK (tx_type IN
    ('OPENING','ALLOCATION','ACCRUAL','CARRY_FORWARD','EXPIRY','ADJUSTMENT','ENCASHMENT','RESERVATION','RESERVATION_RELEASE','CONSUMPTION','CONSUMPTION_REVERSAL'));

CREATE TABLE encashment_request (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    employee_id      UUID          NOT NULL REFERENCES employee_profile(id),
    leave_type_id    UUID          NOT NULL REFERENCES leave_type(id),
    leave_year       INT           NOT NULL,
    days             NUMERIC(5,1)  NOT NULL CHECK (days > 0),
    reason           VARCHAR(500),
    status           VARCHAR(12)   NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    decided_by       UUID,
    decided_at       TIMESTAMPTZ,
    decision_comment VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0
);
CREATE INDEX ix_encashment_org_status ON encashment_request (organization_id, status);
CREATE INDEX ix_encashment_employee ON encashment_request (employee_id, leave_type_id, leave_year);

-- Work from home and on-duty (official work away from the office). Not leave: no balance is charged.
ALTER TABLE leave_settings ADD COLUMN wfh_days_per_month INT CHECK (wfh_days_per_month IS NULL OR wfh_days_per_month BETWEEN 0 AND 31);
CREATE TABLE work_request (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    employee_id      UUID          NOT NULL REFERENCES employee_profile(id),
    kind             VARCHAR(10)   NOT NULL CHECK (kind IN ('WFH', 'ON_DUTY')),
    start_date       DATE          NOT NULL,
    end_date         DATE          NOT NULL,
    days             NUMERIC(4,1)  NOT NULL CHECK (days > 0),
    place            VARCHAR(120),
    reason           VARCHAR(500)  NOT NULL,
    status           VARCHAR(12)   NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    decided_by       UUID,
    decided_at       TIMESTAMPTZ,
    decision_comment VARCHAR(500),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0,
    CHECK (end_date >= start_date)
);
CREATE INDEX ix_work_request_org_status ON work_request (organization_id, status);
CREATE INDEX ix_work_request_employee ON work_request (employee_id, start_date);

-- Private calendar (iCal) feed: one secret link per user. Only a SHA-256 hash of the token is stored.
CREATE TABLE calendar_feed (
    user_id          UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    token_hash       VARCHAR(64)   NOT NULL UNIQUE,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    last_used_at     TIMESTAMPTZ
);
