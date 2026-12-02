-- Module: hr.employees (version range V2_x)

CREATE TABLE department (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    code             VARCHAR(30)   NOT NULL,
    name             VARCHAR(150)  NOT NULL,
    parent_id        UUID          REFERENCES department(id),
    active           BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0,
    UNIQUE (organization_id, code)
);

CREATE TABLE employee_profile (
    id               UUID PRIMARY KEY,
    organization_id  UUID          NOT NULL REFERENCES organization(id),
    user_id          UUID          UNIQUE REFERENCES app_user(id),
    employee_code    VARCHAR(40)   NOT NULL,
    first_name       VARCHAR(100)  NOT NULL,
    last_name        VARCHAR(100)  NOT NULL,
    email            VARCHAR(254)  NOT NULL,
    job_title        VARCHAR(150),
    department_id    UUID          REFERENCES department(id),
    manager_id       UUID          REFERENCES employee_profile(id),
    join_date        DATE          NOT NULL,
    exit_date        DATE,
    status           VARCHAR(20)   NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','INACTIVE')),
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0,
    UNIQUE (organization_id, employee_code),
    CHECK (manager_id IS NULL OR manager_id <> id),
    CHECK (exit_date IS NULL OR exit_date >= join_date)
);
CREATE INDEX ix_employee_org ON employee_profile (organization_id);
CREATE INDEX ix_employee_manager ON employee_profile (manager_id);
CREATE INDEX ix_employee_department ON employee_profile (department_id);
