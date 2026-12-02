package com.hrp.hr.leave.domain;

import java.util.Set;

public enum LeaveStatus {
    DRAFT, PENDING, APPROVED, REJECTED, CANCELLED;

    /** Allowed state transitions of the approval workflow. */
    public boolean canTransitionTo(LeaveStatus target) {
        return switch (this) {
            case DRAFT -> target == PENDING || target == CANCELLED;
            case PENDING -> Set.of(APPROVED, REJECTED, CANCELLED).contains(target);
            case APPROVED -> target == CANCELLED;
            case REJECTED, CANCELLED -> false;
        };
    }

    /** Statuses that occupy dates on the employee's calendar (used for overlap checks). */
    public boolean occupiesDates() {
        return this == PENDING || this == APPROVED;
    }
}
