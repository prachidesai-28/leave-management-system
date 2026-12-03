package com.hrp.hr.leave.service;

import com.hrp.hr.leave.domain.LeavePolicy;
import com.hrp.hr.leave.domain.LeavePolicyRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Selects the policy version in force on a given date. */
@Service
public class PolicyResolver {

    private final LeavePolicyRepository policies;

    public PolicyResolver(LeavePolicyRepository policies) {
        this.policies = policies;
    }

    public Optional<LeavePolicy> effectiveOn(UUID leaveTypeId, LocalDate date) {
        List<LeavePolicy> found = policies.findEffective(leaveTypeId, date);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    /** Policy governing a calendar leave year (January to December). */
    public Optional<LeavePolicy> forYear(UUID leaveTypeId, int year) {
        return forYear(leaveTypeId, com.hrp.hr.leave.engine.LeaveYear.CALENDAR, year);
    }

    /** Policy governing a leave year's upfront allocation: the one in force on its first day, else the first that starts in the year. */
    public Optional<LeavePolicy> forYear(UUID leaveTypeId, com.hrp.hr.leave.engine.LeaveYear leaveYear, int year) {
        LocalDate first = leaveYear.start(year);
        Optional<LeavePolicy> atStart = effectiveOn(leaveTypeId, first);
        if (atStart.isPresent()) return atStart;
        return policies.findOverlapping(leaveTypeId, first, leaveYear.end(year)).stream().findFirst();
    }
}
