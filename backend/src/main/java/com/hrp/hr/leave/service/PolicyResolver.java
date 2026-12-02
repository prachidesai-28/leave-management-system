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

    /** Policy governing a leave year's upfront allocation: the one in force on 1 January, else the first that starts in the year. */
    public Optional<LeavePolicy> forYear(UUID leaveTypeId, int year) {
        LocalDate jan1 = LocalDate.of(year, 1, 1);
        Optional<LeavePolicy> atStart = effectiveOn(leaveTypeId, jan1);
        if (atStart.isPresent()) return atStart;
        return policies.findOverlapping(leaveTypeId, jan1, LocalDate.of(year, 12, 31)).stream().findFirst();
    }
}
