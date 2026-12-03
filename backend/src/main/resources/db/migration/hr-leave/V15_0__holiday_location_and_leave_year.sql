-- Holidays can apply to one work location (NULL = every location).
ALTER TABLE holiday ADD COLUMN location VARCHAR(60);
ALTER TABLE holiday DROP CONSTRAINT IF EXISTS holiday_organization_id_holiday_date_key;
CREATE UNIQUE INDEX ux_holiday_org_date_location ON holiday (organization_id, holiday_date, COALESCE(lower(location), ''));

-- Leave year: 1 = January-December; 4 = April-March (labelled by the year it starts in).
ALTER TABLE leave_settings ADD COLUMN leave_year_start_month INT NOT NULL DEFAULT 1
    CHECK (leave_year_start_month BETWEEN 1 AND 12);

-- Hourly (short) leave: hours are charged as hours / hours_per_day days.
ALTER TABLE leave_settings ADD COLUMN hours_per_day NUMERIC(4,2) NOT NULL DEFAULT 8 CHECK (hours_per_day > 0 AND hours_per_day <= 24);
ALTER TABLE leave_type ADD COLUMN allow_hourly BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE leave_request ADD COLUMN hours NUMERIC(4,2) CHECK (hours IS NULL OR (hours > 0 AND hours <= 24));

-- Comp-off: an employee asks for time off in lieu of a weekend/holiday worked; once approved it is
-- credited to the comp-off leave type and lapses (if unused) after comp_off_expiry_days.
ALTER TABLE leave_settings ADD COLUMN comp_off_expiry_days INT NOT NULL DEFAULT 90 CHECK (comp_off_expiry_days BETWEEN 7 AND 366);
CREATE TABLE comp_off_request (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    employee_id      UUID          NOT NULL REFERENCES employee_profile(id),
    work_date        DATE          NOT NULL,
    days             NUMERIC(3,1)  NOT NULL CHECK (days IN (0.5, 1.0)),
    reason           VARCHAR(500)  NOT NULL,
    status           VARCHAR(12)   NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    decided_by       UUID,
    decided_at       TIMESTAMPTZ,
    decision_comment VARCHAR(500),
    expires_on       DATE,
    expired          BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0
);
CREATE UNIQUE INDEX ux_comp_off_active_day ON comp_off_request (employee_id, work_date) WHERE status IN ('PENDING', 'APPROVED');
CREATE INDEX ix_comp_off_org_status ON comp_off_request (organization_id, status);
