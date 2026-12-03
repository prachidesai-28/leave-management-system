-- Gender is optional and used only for leave eligibility (Maternity, Paternity).
ALTER TABLE employee_profile ADD COLUMN gender VARCHAR(10)
    CHECK (gender IS NULL OR gender IN ('FEMALE', 'MALE', 'OTHER'));
