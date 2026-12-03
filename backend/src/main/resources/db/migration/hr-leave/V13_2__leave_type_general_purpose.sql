-- General-purpose leave (CL, EL, comp-off) can be used for any reason and is suggested when planning a break.
-- Special leave (maternity, paternity, bereavement, marriage, restricted holidays) is only for its own event:
-- it is never suggested automatically and never nudged as "use it before it lapses".
ALTER TABLE leave_type ADD COLUMN general_purpose BOOLEAN NOT NULL DEFAULT TRUE;

UPDATE leave_type SET general_purpose = FALSE WHERE code = 'ML';
