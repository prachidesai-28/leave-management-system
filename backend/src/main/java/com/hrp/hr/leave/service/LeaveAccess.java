package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.LeaveRequest;
import com.hrp.hr.leave.domain.LeaveStatus;
import com.hrp.hr.leave.domain.LeaveType;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Resource-level authorization for leave data. Every service and AI tool goes through these checks;
 * frontend visibility is never relied upon.
 */
@Service
public class LeaveAccess {

    private final EmployeeDirectory directory;
    private final ApprovalRouting routing;

    public LeaveAccess(EmployeeDirectory directory, ApprovalRouting routing) {
        this.directory = directory;
        this.routing = routing;
    }

    public enum Scope { SELF, TEAM, ORG }

    /**
     * The user's "team": for department HR, every active employee of the department they are
     * appointed to. Users without an HR appointment fall back to their reporting line.
     */
    public Set<UUID> teamMembers(CurrentUser user) {
        Optional<UUID> dept = directory.hrDepartment(user.organizationId(), user.userId());
        if (dept.isPresent()) {
            return directory.inDepartment(user.organizationId(), dept.get()).stream().map(EmployeeRef::id)
                    .collect(Collectors.toCollection(HashSet::new));
        }
        if (user.employeeId() == null) return new HashSet<>();
        return directory.reportingLine(user.organizationId(), user.employeeId()).stream().map(EmployeeRef::id)
                .collect(Collectors.toCollection(HashSet::new));
    }

    /** Employees whose leave the user may read, or empty Optional meaning "the whole organization". */
    public Optional<Set<UUID>> readableEmployees(CurrentUser user) {
        if (user.has(Permissions.LEAVE_ORG_READ)) return Optional.empty();
        Set<UUID> ids = new HashSet<>();
        if (user.employeeId() != null) ids.add(user.employeeId());
        if (user.has(Permissions.LEAVE_TEAM_READ)) ids.addAll(teamMembers(user));
        return Optional.of(ids);
    }

    /** Resolves the employee set for an explicitly requested scope, rejecting scopes the user lacks. */
    public Optional<Set<UUID>> employeesForScope(CurrentUser user, Scope scope) {
        return switch (scope) {
            case SELF -> {
                if (user.employeeId() == null) throw ApiException.forbidden("No employee profile is linked to your account");
                yield Optional.of(Set.of(user.employeeId()));
            }
            case TEAM -> {
                if (!user.hasAny(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ)) {
                    throw ApiException.forbidden("You do not have access to team leave data");
                }
                yield Optional.of(teamMembers(user));
            }
            case ORG -> {
                if (!user.has(Permissions.LEAVE_ORG_READ)) throw ApiException.forbidden("You do not have access to organization-wide leave data");
                yield Optional.empty();
            }
        };
    }

    public Scope widestScope(CurrentUser user) {
        if (user.has(Permissions.LEAVE_ORG_READ)) return Scope.ORG;
        if (user.has(Permissions.LEAVE_TEAM_READ)) return Scope.TEAM;
        return Scope.SELF;
    }

    public boolean canViewEmployee(CurrentUser user, UUID employeeId) {
        return readableEmployees(user).map(s -> s.contains(employeeId)).orElse(true);
    }

    public void requireViewEmployee(CurrentUser user, UUID employeeId) {
        // 404 rather than 403 so callers cannot probe which ids exist.
        if (!canViewEmployee(user, employeeId)) throw ApiException.notFound("Employee");
    }

    public void requireView(CurrentUser user, LeaveRequest request) {
        if (!request.getOrganizationId().equals(user.organizationId())
                || (!canViewEmployee(user, request.getEmployeeId()) && !routing.involved(user, request))) {
            throw ApiException.notFound("Leave request");
        }
        // Drafts are private to their author.
        if (request.getStatus() == LeaveStatus.DRAFT && !request.getEmployeeId().equals(user.employeeId())) {
            throw ApiException.notFound("Leave request");
        }
    }

    /** Medical reasons/documents: only the employee and holders of leave.medical.read who can see the employee. */
    public boolean canSeeSensitive(CurrentUser user, LeaveRequest request, LeaveType type) {
        if (request.getEmployeeId().equals(user.employeeId())) return true;
        if (!type.isMedical()) return canViewEmployee(user, request.getEmployeeId()) || routing.involved(user, request);
        return user.has(Permissions.LEAVE_MEDICAL_READ) && canViewEmployee(user, request.getEmployeeId());
    }

    public enum DecisionBlock { NONE, OWN_REQUEST, NOT_PENDING, HR_REQUEST, OTHER_STEP, NOT_AUTHORIZED }

    /**
     * Approval chain (see {@link ApprovalRouting}): each step is decided by its approvers or their delegates.
     * By default the only step is department HR; requests from HR staff go to a Super Admin. A Super Admin
     * (leave.org.decide) may decide the current step of any request but their own.
     */
    public DecisionBlock decisionBlock(CurrentUser user, LeaveRequest request) {
        if (request.getEmployeeId().equals(user.employeeId())) return DecisionBlock.OWN_REQUEST;
        if (request.getStatus() != LeaveStatus.PENDING) return DecisionBlock.NOT_PENDING;
        if (routing.isCurrentApprover(user, request)) return DecisionBlock.NONE;
        if (user.has(Permissions.LEAVE_ORG_DECIDE)) return DecisionBlock.NONE;
        Optional<EmployeeRef> emp = directory.find(user.organizationId(), request.getEmployeeId());
        if (emp.isPresent() && user.has(Permissions.LEAVE_TEAM_DECIDE)) {
            Optional<UUID> dept = directory.hrDepartment(user.organizationId(), user.userId());
            if (dept.isPresent() && dept.get().equals(emp.get().departmentId())) {
                if (isHrStaff(user.organizationId(), emp.get())) return DecisionBlock.HR_REQUEST;
                return DecisionBlock.OTHER_STEP;
            }
        }
        if (emp.isPresent() && ApprovalRouting.chainOf(request).stream().anyMatch(a ->
                routing.approversFor(user.organizationId(), emp.get(), a).contains(user.userId()))) {
            return DecisionBlock.OTHER_STEP;
        }
        return DecisionBlock.NOT_AUTHORIZED;
    }

    public void requireDecide(CurrentUser user, LeaveRequest request) {
        switch (decisionBlock(user, request)) {
            case NONE -> { }
            case OWN_REQUEST -> throw ApiException.forbidden("You cannot decide on your own leave request");
            case NOT_PENDING -> throw ApiException.conflict("ALREADY_DECIDED", "This request is no longer pending (current status: " + request.getStatus() + ")");
            case HR_REQUEST -> throw ApiException.forbidden("Leave requests from HR staff are approved by a Super Admin");
            case OTHER_STEP -> throw ApiException.forbidden("This request is waiting for " + ApprovalRouting.currentStep(request).label
                    + " (step " + request.getApprovalStep() + " of " + ApprovalRouting.chainOf(request).size() + ")");
            case NOT_AUTHORIZED -> throw ApiException.forbidden("You are not an authorized approver for this request");
        }
    }

    /** Employees whose pending requests the user may decide. Empty Optional = all in organization. */
    public Optional<Set<UUID>> decidableEmployees(CurrentUser user) {
        if (user.has(Permissions.LEAVE_ORG_DECIDE)) return Optional.empty();
        if (!user.has(Permissions.LEAVE_TEAM_DECIDE)) return Optional.of(Set.of());
        Optional<UUID> dept = directory.hrDepartment(user.organizationId(), user.userId());
        if (dept.isEmpty()) return Optional.of(Set.of());
        Set<UUID> hrUsers = directory.allHrUserIds(user.organizationId());
        return Optional.of(directory.inDepartment(user.organizationId(), dept.get()).stream()
                .filter(e -> e.userId() == null || !hrUsers.contains(e.userId()))
                .filter(e -> !e.id().equals(user.employeeId()))
                .map(EmployeeRef::id).collect(Collectors.toSet()));
    }

    /** True when the employee's account is an appointed department HR. */
    public boolean isHrStaff(UUID orgId, EmployeeRef emp) {
        return emp.userId() != null && directory.hrDepartment(orgId, emp.userId()).isPresent();
    }
}
