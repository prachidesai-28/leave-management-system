-- Combined leave: one continuous absence split across several leave types (e.g. 2 CL + 2 EL + 4 ML).
-- Each part is an ordinary leave request; the parts share a group id and are submitted together.
ALTER TABLE leave_request ADD COLUMN combined_group_id UUID;
CREATE INDEX ix_leave_request_combined_group ON leave_request (combined_group_id) WHERE combined_group_id IS NOT NULL;
