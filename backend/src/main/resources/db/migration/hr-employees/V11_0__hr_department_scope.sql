-- Department HR: each HR account is appointed to one department and only sees, reports on and
-- approves leave for that department. Requests from HR accounts go to Super Admins.
CREATE TABLE hr_department_assignment (
    user_id          UUID        PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    organization_id  UUID        NOT NULL REFERENCES organization(id),
    department_id    UUID        NOT NULL REFERENCES department(id),
    assigned_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    assigned_by      UUID
);
CREATE INDEX ix_hr_assignment_dept ON hr_department_assignment (organization_id, department_id);

-- Existing HR accounts keep working: they are appointed to their own department.
INSERT INTO hr_department_assignment (user_id, organization_id, department_id)
SELECT u.id, e.organization_id, e.department_id
FROM app_user u
JOIN user_role r ON r.user_id = u.id AND r.role_code = 'HR_ADMIN'
JOIN employee_profile e ON e.user_id = u.id
WHERE e.department_id IS NOT NULL;
