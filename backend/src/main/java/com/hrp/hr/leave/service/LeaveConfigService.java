package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.leave.domain.*;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** HR configuration of leave types, versioned policies, holidays, working calendar and staffing rules. */
@Service
public class LeaveConfigService {

    private final LeaveTypeRepository types;
    private final LeavePolicyRepository policies;
    private final HolidayRepository holidays;
    private final LeaveSettingsRepository settings;
    private final StaffingRuleRepository staffingRules;
    private final OrganizationRepository organizations;
    private final EmployeeDirectory directory;
    private final AuditService audit;
    private final Clock clock;

    public LeaveConfigService(LeaveTypeRepository types, LeavePolicyRepository policies, HolidayRepository holidays,
                              LeaveSettingsRepository settings, StaffingRuleRepository staffingRules,
                              OrganizationRepository organizations, EmployeeDirectory directory, AuditService audit, Clock clock) {
        this.types = types;
        this.policies = policies;
        this.holidays = holidays;
        this.settings = settings;
        this.staffingRules = staffingRules;
        this.organizations = organizations;
        this.directory = directory;
        this.audit = audit;
        this.clock = clock;
    }

    // ------------------------------------------------------------ leave types

    public record LeaveTypeInput(String code, String name, String description, String color, boolean allowHalfDay,
                                 boolean medical, boolean active, boolean paid, String eligibleGender, boolean generalPurpose,
                                 boolean allowHourly) {
        public LeaveTypeInput(String code, String name, String description, String color, boolean allowHalfDay,
                              boolean medical, boolean active, boolean paid, String eligibleGender, boolean generalPurpose) {
            this(code, name, description, color, allowHalfDay, medical, active, paid, eligibleGender, generalPurpose, false);
        }
        public LeaveTypeInput(String code, String name, String description, String color, boolean allowHalfDay,
                              boolean medical, boolean active) {
            this(code, name, description, color, allowHalfDay, medical, active, true, "ANY", true);
        }
    }

    private static String gender(String g) {
        if (g == null || g.isBlank()) return "ANY";
        String v = g.trim().toUpperCase(Locale.ROOT);
        if (!Set.of("ANY", "FEMALE", "MALE").contains(v)) throw ApiException.badRequest("INVALID_GENDER", "Eligibility must be ANY, FEMALE or MALE");
        return v;
    }

    @Transactional
    public LeaveType createType(CurrentUser user, LeaveTypeInput in) {
        require(user);
        String code = in.code().trim().toUpperCase(Locale.ROOT);
        if (types.findByOrganizationIdAndCodeIgnoreCase(user.organizationId(), code).isPresent()) {
            throw ApiException.conflict("LEAVE_TYPE_EXISTS", "A leave type with this code already exists");
        }
        LeaveType t = new LeaveType(user.organizationId(), code, in.name().trim(), color(in.color()), in.medical());
        t.setDescription(in.description());
        t.setAllowHalfDay(in.allowHalfDay());
        t.setActive(in.active());
        t.setPaid(in.paid());
        t.setEligibleGender(gender(in.eligibleGender()));
        t.setGeneralPurpose(in.generalPurpose());
        t.setAllowHourly(in.allowHourly());
        types.save(t);
        audit.record(user, "leave.type.created", "leave_type", t.getId(), Map.of("code", code, "paid", in.paid()));
        return t;
    }

    @Transactional
    public LeaveType updateType(CurrentUser user, UUID id, LeaveTypeInput in, long version) {
        require(user);
        LeaveType t = types.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave type"));
        if (t.getVersion() != version) throw ApiException.conflict("STALE_DATA", "This leave type was changed by someone else.");
        t.setName(in.name().trim());
        t.setDescription(in.description());
        t.setColor(color(in.color()));
        t.setAllowHalfDay(in.allowHalfDay());
        t.setMedical(in.medical());
        t.setActive(in.active());
        t.setPaid(in.paid());
        t.setEligibleGender(gender(in.eligibleGender()));
        t.setGeneralPurpose(in.generalPurpose());
        t.setAllowHourly(in.allowHourly());
        types.save(t);
        audit.record(user, "leave.type.updated", "leave_type", id, Map.of("active", in.active(), "medical", in.medical()));
        return t;
    }

    // ------------------------------------------------------------ policies

    /**
     * Creates a new policy version effective from {@code effectiveFrom}. The previous open-ended version is
     * closed on the preceding day. Existing requests keep the version they were evaluated with.
     */
    @Transactional
    public LeavePolicy createPolicyVersion(CurrentUser user, UUID leaveTypeId, LocalDate effectiveFrom, LeavePolicy.Rules rules) {
        require(user);
        LeaveType type = types.findByIdAndOrganizationId(leaveTypeId, user.organizationId()).orElseThrow(() -> ApiException.notFound("Leave type"));
        validateRules(rules);
        Optional<LeavePolicy> latest = policies.findFirstByLeaveTypeIdOrderByVersionNoDesc(leaveTypeId);
        if (latest.isPresent() && !effectiveFrom.isAfter(latest.get().getEffectiveFrom())) {
            throw ApiException.unprocessable("INVALID_EFFECTIVE_DATE",
                    "A new version must start after the current version's effective date (" + latest.get().getEffectiveFrom() + ")");
        }
        latest.ifPresent(p -> {
            if (p.getEffectiveTo() == null || !p.getEffectiveTo().isBefore(effectiveFrom)) p.closeOn(effectiveFrom.minusDays(1));
            policies.save(p);
        });
        int version = latest.map(p -> p.getVersionNo() + 1).orElse(1);
        LeavePolicy policy = new LeavePolicy(user.organizationId(), leaveTypeId, version, effectiveFrom, rules, user.userId());
        policies.save(policy);
        audit.record(user, "leave.policy.version_created", "leave_policy", policy.getId(),
                Map.of("leaveType", type.getCode(), "version", version, "effectiveFrom", effectiveFrom.toString(),
                        "annualAllocation", rules.annualAllocation().toPlainString(), "accrual", rules.accrualMethod().name()));
        return policy;
    }

    static void validateRules(LeavePolicy.Rules r) {
        if (r.annualAllocation() == null || r.annualAllocation().signum() < 0 || r.annualAllocation().compareTo(new BigDecimal("366")) > 0) {
            throw ApiException.badRequest("INVALID_POLICY", "Annual allocation must be between 0 and 366");
        }
        if (r.accrualMethod() == null) throw ApiException.badRequest("INVALID_POLICY", "Accrual method is required");
        if (r.carryForwardMax() == null || r.carryForwardMax().signum() < 0) throw ApiException.badRequest("INVALID_POLICY", "Carry-forward cap must be zero or more");
        if (r.carryForwardExpiryMonths() != null && (r.carryForwardExpiryMonths() < 1 || r.carryForwardExpiryMonths() > 12)) {
            throw ApiException.badRequest("INVALID_POLICY", "Carry-forward expiry must be 1-12 months");
        }
        if (r.minNoticeDays() < 0 || r.minNoticeDays() > 365) throw ApiException.badRequest("INVALID_POLICY", "Minimum notice must be 0-365 days");
        if (r.maxConsecutiveDays() != null && r.maxConsecutiveDays().signum() <= 0) throw ApiException.badRequest("INVALID_POLICY", "Maximum consecutive days must be positive");
        if (r.documentRequiredAfterDays() != null && r.documentRequiredAfterDays().signum() < 0) throw ApiException.badRequest("INVALID_POLICY", "Document threshold must be zero or more");
    }

    // ------------------------------------------------------------ holidays

    @Transactional
    public Holiday addHoliday(CurrentUser user, LocalDate date, String name, boolean aiAssisted) {
        return addHoliday(user, date, name, null, aiAssisted);
    }

    /** @param location null = every work location; otherwise only employees at that location get the day off. */
    @Transactional
    public Holiday addHoliday(CurrentUser user, LocalDate date, String name, String location, boolean aiAssisted) {
        require(user);
        if (name == null || name.isBlank() || name.length() > 150) throw ApiException.badRequest("INVALID_HOLIDAY", "Holiday name is required (max 150 characters)");
        String loc = location == null || location.isBlank() ? null : location.trim();
        if (loc != null && loc.length() > 60) throw ApiException.badRequest("INVALID_HOLIDAY", "Location is at most 60 characters");
        for (Holiday existing : holidays.findByOrganizationIdAndDate(user.organizationId(), date)) {
            if (existing.getLocation() == null || loc == null || existing.getLocation().equalsIgnoreCase(loc)) {
                throw ApiException.conflict("HOLIDAY_EXISTS", "A holiday already exists on " + date
                        + (existing.getLocation() == null ? " for every location" : " for " + existing.getLocation()));
            }
        }
        Holiday h = new Holiday(user.organizationId(), date, name.trim(), loc);
        holidays.save(h);
        Map<String, Object> details = loc == null ? Map.of("date", date.toString(), "name", h.getName())
                : Map.of("date", date.toString(), "name", h.getName(), "location", loc);
        if (aiAssisted) audit.recordAiAssisted(user, "leave.holiday.created", "holiday", h.getId(), details);
        else audit.record(user, "leave.holiday.created", "holiday", h.getId(), details);
        return h;
    }

    @Transactional
    public void deleteHoliday(CurrentUser user, UUID id) {
        require(user);
        Holiday h = holidays.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Holiday"));
        holidays.delete(h);
        audit.record(user, "leave.holiday.deleted", "holiday", id, Map.of("date", h.getDate().toString(), "name", h.getName()));
    }

    // ------------------------------------------------------------ calendar & settings

    @Transactional
    public Organization updateWorkingCalendar(CurrentUser user, Set<DayOfWeek> workingDays, String timezone, long version) {
        require(user);
        Organization org = organizations.findById(user.organizationId()).orElseThrow();
        if (org.getVersion() != version) throw ApiException.conflict("STALE_DATA", "Calendar settings were changed by someone else.");
        try {
            ZoneId.of(timezone);
        } catch (Exception e) {
            throw ApiException.badRequest("INVALID_TIMEZONE", "Unknown timezone");
        }
        if (workingDays == null || workingDays.isEmpty()) throw ApiException.badRequest("INVALID_WORKING_DAYS", "At least one working day is required");
        org.setWorkingDays(workingDays);
        org.setTimezone(timezone);
        organizations.saveAndFlush(org);
        audit.record(user, "leave.calendar.updated", "organization", org.getId(), Map.of("workingDays", workingDays.toString(), "timezone", timezone));
        return org;
    }

    @Transactional
    public LeaveSettings settings(UUID orgId) {
        return settings.findById(orgId).orElseGet(() -> settings.save(new LeaveSettings(orgId)));
    }

    @Transactional
    public LeaveSettings updateSettings(CurrentUser user, int slaHours, BigDecimal largeAdjustment, int maxDocumentBytes, long version) {
        LeaveSettings s = settings(user.organizationId());
        return updateSettings(user, slaHours, largeAdjustment, maxDocumentBytes, s.getLeaveYearStartMonth(), s.getHoursPerDay(), s.getCompOffExpiryDays(), version);
    }

    @Transactional
    public LeaveSettings updateSettings(CurrentUser user, int slaHours, BigDecimal largeAdjustment, int maxDocumentBytes,
                                        int leaveYearStartMonth, BigDecimal hoursPerDay, int compOffExpiryDays, long version) {
        require(user);
        LeaveSettings s = settings(user.organizationId());
        if (s.getVersion() != version) throw ApiException.conflict("STALE_DATA", "Settings were changed by someone else.");
        if (slaHours < 1 || slaHours > 720) throw ApiException.badRequest("INVALID_SETTINGS", "Approval SLA must be 1-720 hours");
        if (largeAdjustment.signum() <= 0) throw ApiException.badRequest("INVALID_SETTINGS", "Large adjustment threshold must be positive");
        if (maxDocumentBytes < 1024 || maxDocumentBytes > 6 * 1024 * 1024) throw ApiException.badRequest("INVALID_SETTINGS", "Max document size must be between 1 KB and 6 MB");
        if (leaveYearStartMonth < 1 || leaveYearStartMonth > 12) throw ApiException.badRequest("INVALID_SETTINGS", "Leave year start month must be 1-12");
        if (hoursPerDay == null || hoursPerDay.compareTo(BigDecimal.ONE) < 0 || hoursPerDay.compareTo(new BigDecimal("24")) > 0) {
            throw ApiException.badRequest("INVALID_SETTINGS", "Hours per day must be 1-24");
        }
        if (compOffExpiryDays < 7 || compOffExpiryDays > 366) throw ApiException.badRequest("INVALID_SETTINGS", "Comp-off expiry must be 7-366 days");
        boolean yearChanged = s.getLeaveYearStartMonth() != leaveYearStartMonth;
        s.update(slaHours, largeAdjustment, maxDocumentBytes);
        s.updateLeaveOptions(leaveYearStartMonth, hoursPerDay, compOffExpiryDays);
        settings.saveAndFlush(s);
        audit.record(user, "leave.settings.updated", "leave_settings", user.organizationId(),
                Map.of("approvalSlaHours", slaHours, "largeAdjustmentThreshold", largeAdjustment.toPlainString(),
                        "leaveYearStartMonth", leaveYearStartMonth, "hoursPerDay", hoursPerDay.toPlainString(),
                        "compOffExpiryDays", compOffExpiryDays, "leaveYearChanged", yearChanged));
        return s;
    }

    // ------------------------------------------------------------ staffing rules

    @Transactional
    public StaffingRule upsertStaffingRule(CurrentUser user, UUID id, UUID departmentId, BigDecimal maxAbsentPercent, Integer minPresent, boolean active) {
        require(user);
        if (maxAbsentPercent == null || maxAbsentPercent.signum() <= 0 || maxAbsentPercent.compareTo(new BigDecimal("100")) > 0) {
            throw ApiException.badRequest("INVALID_RULE", "Maximum absent percentage must be between 0 and 100");
        }
        if (minPresent != null && minPresent < 0) throw ApiException.badRequest("INVALID_RULE", "Minimum present must be zero or more");
        if (departmentId != null && directory.departments(user.organizationId()).stream().noneMatch(d -> d.id().equals(departmentId))) {
            throw ApiException.badRequest("INVALID_DEPARTMENT", "Department not found");
        }
        StaffingRule rule;
        if (id != null) {
            rule = staffingRules.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Staffing rule"));
            rule.update(maxAbsentPercent, minPresent, active);
        } else {
            rule = new StaffingRule(user.organizationId(), departmentId, maxAbsentPercent, minPresent);
        }
        staffingRules.save(rule);
        audit.record(user, "leave.staffing_rule.saved", "staffing_rule", rule.getId(),
                Map.of("maxAbsentPercent", maxAbsentPercent.toPlainString(), "department", String.valueOf(departmentId)));
        return rule;
    }

    @Transactional
    public void deleteStaffingRule(CurrentUser user, UUID id) {
        require(user);
        StaffingRule rule = staffingRules.findByIdAndOrganizationId(id, user.organizationId()).orElseThrow(() -> ApiException.notFound("Staffing rule"));
        staffingRules.delete(rule);
        audit.record(user, "leave.staffing_rule.deleted", "staffing_rule", id, Map.of());
    }

    private static void require(CurrentUser user) {
        CurrentUserProvider.require(user, Permissions.LEAVE_CONFIG_MANAGE);
    }

    private static String color(String c) {
        if (c == null || c.isBlank()) return "#6366f1";
        if (!c.matches("^#[0-9a-fA-F]{6}$")) throw ApiException.badRequest("INVALID_COLOR", "Color must be a hex value like #4f46e5");
        return c;
    }

    LocalDate today() {
        return LocalDate.now(clock);
    }
}
