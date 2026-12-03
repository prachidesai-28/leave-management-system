-- Paid vs unpaid leave and gender eligibility.
-- paid = FALSE marks Leave Without Pay (loss of pay): days are deducted from salary, not from a balance.
-- eligible_gender restricts a type (e.g. Maternity to FEMALE, Paternity to MALE). An employee whose
-- gender is not recorded stays eligible, so HR decides at approval time.
ALTER TABLE leave_type ADD COLUMN paid BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE leave_type ADD COLUMN eligible_gender VARCHAR(10) NOT NULL DEFAULT 'ANY'
    CHECK (eligible_gender IN ('ANY', 'FEMALE', 'MALE'));

UPDATE leave_type SET eligible_gender = 'FEMALE' WHERE code = 'ML';
