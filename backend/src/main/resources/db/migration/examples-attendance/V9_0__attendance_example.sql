-- Module: examples.attendance (REFERENCE EXAMPLE, not a production attendance system).
-- Owns only this table. It is populated exclusively from leave.request.* domain events;
-- it never reads hr.leave tables.

CREATE TABLE attendance_authorized_absence (
    id                UUID PRIMARY KEY,
    organization_id   UUID          NOT NULL,
    employee_id       UUID          NOT NULL,
    absence_date      DATE          NOT NULL,
    portion           VARCHAR(20)   NOT NULL,
    leave_request_id  UUID          NOT NULL,
    source_event_id   UUID          NOT NULL,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    UNIQUE (leave_request_id, absence_date)
);
CREATE INDEX ix_attendance_absence_emp ON attendance_authorized_absence (employee_id, absence_date);

CREATE TABLE attendance_processed_event (
    event_id      UUID PRIMARY KEY,
    processed_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
