package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.LeaveRequest;
import com.hrp.hr.leave.domain.LeaveStatus;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.security.AppUser;
import com.hrp.platform.security.AppUserRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * Who approves a leave request, step by step.
 *
 * <p>An organization configures an ordered chain of up to 5 steps, for example reporting manager, then
 * department HR, then a Super Admin for requests of 10 days or more. The chain that applies to a request
 * is fixed when it is submitted. Steps whose approver does not exist (no reporting manager with a login)
 * are skipped. Without configuration the chain is the original single step: department HR.
 *
 * <p>Approvers can delegate their approvals to a colleague for a date range (out of office).
 */
@Service
public class ApprovalRouting {

    public enum Approver {
        REPORTING_MANAGER("Reporting manager"), DEPARTMENT_HR("Department HR"), SUPER_ADMIN("Super Admin");

        public final String label;

        Approver(String label) { this.label = label; }
    }

    public static final int MAX_STEPS = 5;
    public static final List<Approver> DEFAULT_CHAIN = List.of(Approver.DEPARTMENT_HR);

    public record Step(int stepNo, Approver approver, BigDecimal minDays) {}

    public record Delegation(UUID id, UUID delegatorUserId, String delegatorName, UUID delegateUserId, String delegateName,
                             LocalDate startDate, LocalDate endDate, boolean activeToday) {}

    public record Candidate(UUID userId, String name) {}

    private final JdbcTemplate jdbc;
    private final EmployeeDirectory directory;
    private final AppUserRepository users;
    private final CalendarService calendars;
    private final AuditService audit;
    private final Clock clock;

    public ApprovalRouting(JdbcTemplate jdbc, EmployeeDirectory directory, AppUserRepository users, CalendarService calendars,
                           AuditService audit, Clock clock) {
        this.jdbc = jdbc;
        this.directory = directory;
        this.users = users;
        this.calendars = calendars;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------ configuration

    /** The configured steps, in order. Empty when the organization uses the default (department HR only). */
    @Transactional(readOnly = true)
    public List<Step> steps(UUID orgId) {
        return jdbc.query("select step_no, approver, min_days from approval_step where organization_id = ? order by step_no",
                (rs, i) -> new Step(rs.getInt(1), Approver.valueOf(rs.getString(2)), rs.getBigDecimal(3)), orgId);
    }

    /** Replaces the whole chain. Requests already waiting keep the chain they were submitted with. */
    @Transactional
    public List<Step> replaceSteps(CurrentUser user, List<Step> steps) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
        if (steps == null || steps.isEmpty()) throw ApiException.badRequest("INVALID_CHAIN", "Add at least one approval step");
        if (steps.size() > MAX_STEPS) throw ApiException.badRequest("INVALID_CHAIN", "Use at most " + MAX_STEPS + " approval steps");
        Set<Approver> seen = EnumSet.noneOf(Approver.class);
        for (Step s : steps) {
            if (s.approver() == null) throw ApiException.badRequest("INVALID_CHAIN", "Every step needs an approver");
            if (!seen.add(s.approver())) throw ApiException.badRequest("INVALID_CHAIN", s.approver().label + " appears more than once");
            if (s.minDays() != null && (s.minDays().signum() <= 0 || s.minDays().compareTo(new BigDecimal("366")) > 0)) {
                throw ApiException.badRequest("INVALID_CHAIN", "Minimum days must be between 0.5 and 366");
            }
        }
        if (steps.stream().allMatch(s -> s.minDays() != null)) {
            throw ApiException.badRequest("INVALID_CHAIN", "At least one step must apply to every request (leave its minimum days empty)");
        }
        jdbc.update("delete from approval_step where organization_id = ?", user.organizationId());
        List<Step> saved = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Step s = new Step(i + 1, steps.get(i).approver(), steps.get(i).minDays());
            jdbc.update("insert into approval_step (id, organization_id, step_no, approver, min_days) values (?, ?, ?, ?, ?)",
                    UUID.randomUUID(), user.organizationId(), s.stepNo(), s.approver().name(), s.minDays());
            saved.add(s);
        }
        audit.record(user, "leave.approval_chain.updated", "organization", user.organizationId(),
                Map.of("steps", saved.stream().map(s -> s.approver().name() + (s.minDays() == null ? "" : ">=" + s.minDays().toPlainString())).toList()));
        return saved;
    }

    // ------------------------------------------------------------ routing

    /** The steps that apply to a request of {@code days} chargeable days from this employee. */
    public List<Approver> resolveChain(UUID orgId, EmployeeRef emp, BigDecimal days) {
        List<Approver> chain = new ArrayList<>();
        Set<UUID> previous = null;
        for (Step s : steps(orgId)) {
            if (s.minDays() != null && days.compareTo(s.minDays()) < 0) continue;
            Set<UUID> people = approversFor(orgId, emp, s.approver());
            if (people.isEmpty()) continue;
            // The same person never approves twice in a row (e.g. the manager is also the department HR).
            if (people.equals(previous)) continue;
            chain.add(s.approver());
            previous = people;
        }
        return chain.isEmpty() ? DEFAULT_CHAIN : chain;
    }

    /** User accounts that decide the given step for this employee (never the employee themself). */
    public Set<UUID> approversFor(UUID orgId, EmployeeRef emp, Approver approver) {
        Set<UUID> out = new LinkedHashSet<>();
        switch (approver) {
            case REPORTING_MANAGER -> {
                if (emp.managerId() != null) directory.find(orgId, emp.managerId()).filter(EmployeeRef::active)
                        .map(EmployeeRef::userId).ifPresent(out::add);
            }
            case DEPARTMENT_HR -> {
                boolean hrStaff = emp.userId() != null && directory.hrDepartment(orgId, emp.userId()).isPresent();
                if (!hrStaff && emp.departmentId() != null) out.addAll(directory.hrUserIds(orgId, emp.departmentId()));
                out.remove(emp.userId());
                if (out.isEmpty()) out.addAll(admins(orgId));
            }
            case SUPER_ADMIN -> out.addAll(admins(orgId));
        }
        out.remove(emp.userId());
        return out;
    }

    private List<UUID> admins(UUID orgId) {
        return users.findActiveByRole(orgId, "PLATFORM_ADMIN").stream().map(AppUser::getId).toList();
    }

    public static List<Approver> chainOf(LeaveRequest r) {
        if (r.getApprovalChain() == null || r.getApprovalChain().isBlank()) return DEFAULT_CHAIN;
        return Arrays.stream(r.getApprovalChain().split(",")).map(Approver::valueOf).toList();
    }

    public static String encode(List<Approver> chain) {
        return String.join(",", chain.stream().map(Enum::name).toList());
    }

    public static Approver currentStep(LeaveRequest r) {
        List<Approver> chain = chainOf(r);
        return chain.get(Math.min(r.getApprovalStep(), chain.size()) - 1);
    }

    public static boolean isLastStep(LeaveRequest r) {
        return r.getApprovalStep() >= chainOf(r).size();
    }

    /** The people who may decide the request's current step, including anyone they delegated to today. */
    public Set<UUID> currentApprovers(LeaveRequest r) {
        if (r.getStatus() != LeaveStatus.PENDING) return Set.of();
        EmployeeRef emp = directory.find(r.getOrganizationId(), r.getEmployeeId()).orElse(null);
        if (emp == null) return Set.of();
        Set<UUID> out = new LinkedHashSet<>(approversFor(r.getOrganizationId(), emp, currentStep(r)));
        out.addAll(delegatesOf(r.getOrganizationId(), out));
        out.remove(emp.userId());
        return out;
    }

    /** The step's own approvers (without delegates), used for notifications. */
    public Set<UUID> stepApprovers(LeaveRequest r) {
        EmployeeRef emp = directory.find(r.getOrganizationId(), r.getEmployeeId()).orElse(null);
        return emp == null ? Set.of() : approversFor(r.getOrganizationId(), emp, currentStep(r));
    }

    public boolean isCurrentApprover(CurrentUser user, LeaveRequest r) {
        return r.getStatus() == LeaveStatus.PENDING && currentApprovers(r).contains(user.userId());
    }

    /** Current approvers and anyone who already decided a step may open the request. */
    public boolean involved(CurrentUser user, LeaveRequest r) {
        if (r.getStatus() == LeaveStatus.DRAFT) return false;
        if (isCurrentApprover(user, r)) return true;
        Integer n = jdbc.queryForObject("select count(*) from approval_decision where leave_request_id = ? and actor_user_id = ?",
                Integer.class, r.getId(), user.userId());
        return n != null && n > 0;
    }

    /** True when the user approves for anyone: a reporting manager with a login, department HR, Super Admin or an active delegate. */
    public boolean isApprover(CurrentUser user) {
        if (user.hasAny(Permissions.LEAVE_TEAM_DECIDE, Permissions.LEAVE_ORG_DECIDE)) return true;
        if (user.employeeId() != null && !directory.reportingLine(user.organizationId(), user.employeeId()).isEmpty()) return true;
        return !delegatorsOf(user.organizationId(), user.userId()).isEmpty();
    }

    // ------------------------------------------------------------ delegation

    private Set<UUID> delegatesOf(UUID orgId, Collection<UUID> delegators) {
        if (delegators.isEmpty()) return Set.of();
        Date today = Date.valueOf(calendars.today(orgId));
        Set<UUID> out = new HashSet<>();
        for (UUID d : delegators) {
            out.addAll(jdbc.queryForList("""
                    select delegate_user_id from approval_delegation
                    where organization_id = ? and delegator_user_id = ? and revoked_at is null and start_date <= ? and end_date >= ?""",
                    UUID.class, orgId, d, today, today));
        }
        return out;
    }

    private List<UUID> delegatorsOf(UUID orgId, UUID delegate) {
        Date today = Date.valueOf(calendars.today(orgId));
        return jdbc.queryForList("""
                select delegator_user_id from approval_delegation
                where organization_id = ? and delegate_user_id = ? and revoked_at is null and start_date <= ? and end_date >= ?""",
                UUID.class, orgId, delegate, today, today);
    }

    /** Delegations the user gave or received that have not ended or been revoked. */
    @Transactional(readOnly = true)
    public List<Delegation> delegations(CurrentUser user) {
        LocalDate today = calendars.today(user.organizationId());
        return jdbc.query("""
                select d.id, d.delegator_user_id, a.display_name, d.delegate_user_id, b.display_name, d.start_date, d.end_date
                from approval_delegation d join app_user a on a.id = d.delegator_user_id join app_user b on b.id = d.delegate_user_id
                where d.organization_id = ? and d.revoked_at is null and d.end_date >= ?
                  and (d.delegator_user_id = ? or d.delegate_user_id = ?)
                order by d.start_date""",
                (rs, i) -> {
                    LocalDate start = rs.getDate(6).toLocalDate();
                    LocalDate end = rs.getDate(7).toLocalDate();
                    return new Delegation(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                            rs.getObject(4, UUID.class), rs.getString(5), start, end, !today.isBefore(start) && !today.isAfter(end));
                }, user.organizationId(), Date.valueOf(today), user.userId(), user.userId());
    }

    @Transactional
    public Delegation delegate(CurrentUser user, UUID delegateUserId, LocalDate start, LocalDate end) {
        if (!isApprover(user)) throw ApiException.forbidden("Only approvers can delegate approvals");
        if (delegateUserId == null || delegateUserId.equals(user.userId())) {
            throw ApiException.badRequest("INVALID_DELEGATE", "Pick a colleague other than yourself");
        }
        AppUser delegate = users.findById(delegateUserId).filter(u -> u.getOrganizationId().equals(user.organizationId()) && u.isActive())
                .orElseThrow(() -> ApiException.badRequest("INVALID_DELEGATE", "That colleague was not found"));
        LocalDate today = calendars.today(user.organizationId());
        if (start == null || end == null || end.isBefore(start)) throw ApiException.badRequest("INVALID_DATES", "End date must be on or after the start date");
        if (end.isBefore(today)) throw ApiException.badRequest("INVALID_DATES", "The delegation must not end in the past");
        if (end.isAfter(start.plusDays(365))) throw ApiException.badRequest("INVALID_DATES", "A delegation can last at most a year");
        Integer overlapping = jdbc.queryForObject("""
                select count(*) from approval_delegation where organization_id = ? and delegator_user_id = ? and revoked_at is null
                and start_date <= ? and end_date >= ?""", Integer.class, user.organizationId(), user.userId(), Date.valueOf(end), Date.valueOf(start));
        if (overlapping != null && overlapping > 0) {
            throw ApiException.conflict("DELEGATION_OVERLAPS", "You already delegated approvals for some of these dates; revoke that first");
        }
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into approval_delegation (id, organization_id, delegator_user_id, delegate_user_id, start_date, end_date, created_at)
                values (?, ?, ?, ?, ?, ?, ?)""", id, user.organizationId(), user.userId(), delegateUserId, Date.valueOf(start), Date.valueOf(end),
                Timestamp.from(clock.instant()));
        audit.record(user, "leave.approval.delegated", "approval_delegation", id,
                Map.of("delegate", delegateUserId.toString(), "start", start.toString(), "end", end.toString()));
        return new Delegation(id, user.userId(), user.displayName(), delegateUserId, delegate.getDisplayName(), start, end,
                !today.isBefore(start) && !today.isAfter(end));
    }

    @Transactional
    public void revoke(CurrentUser user, UUID id) {
        int n = jdbc.update("update approval_delegation set revoked_at = ? where id = ? and organization_id = ? and delegator_user_id = ? and revoked_at is null",
                Timestamp.from(clock.instant()), id, user.organizationId(), user.userId());
        if (n == 0) throw ApiException.notFound("Delegation");
        audit.record(user, "leave.approval.delegation_revoked", "approval_delegation", id, Map.of());
    }

    /** Colleagues who can receive a delegation: active accounts in the organization (names only). */
    @Transactional(readOnly = true)
    public List<Candidate> candidates(CurrentUser user) {
        if (!isApprover(user)) throw ApiException.forbidden("Only approvers can delegate approvals");
        return jdbc.query("select id, display_name from app_user where organization_id = ? and status = 'ACTIVE' and id <> ? order by display_name",
                (rs, i) -> new Candidate(rs.getObject(1, UUID.class), rs.getString(2)), user.organizationId(), user.userId());
    }
}
