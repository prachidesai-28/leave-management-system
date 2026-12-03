package com.hrp.hr.leave.web;

import com.hrp.hr.leave.domain.*;
import com.hrp.hr.leave.service.LeaveConfigService;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/leave/config")
public class LeaveConfigController {

    private final LeaveConfigService config;
    private final LeavePolicyRepository policies;
    private final LeaveTypeRepository types;
    private final StaffingRuleRepository staffingRules;
    private final OrganizationRepository organizations;
    private final CurrentUserProvider users;

    public LeaveConfigController(LeaveConfigService config, LeavePolicyRepository policies, LeaveTypeRepository types,
                                 StaffingRuleRepository staffingRules, OrganizationRepository organizations, CurrentUserProvider users) {
        this.config = config;
        this.policies = policies;
        this.types = types;
        this.staffingRules = staffingRules;
        this.organizations = organizations;
        this.users = users;
    }

    public record TypeRequest(@NotBlank @Size(max = 10) @Pattern(regexp = "^[A-Za-z0-9]+$") String code,
                              @NotBlank @Size(max = 100) String name, @Size(max = 500) String description,
                              @Size(max = 20) String color, boolean allowHalfDay, boolean medical, boolean active, Long version,
                              Boolean paid, @Pattern(regexp = "^(ANY|FEMALE|MALE)?$") String eligibleGender, Boolean generalPurpose,
                              Boolean allowHourly) {}

    public record PolicyRequest(@NotNull LocalDate effectiveFrom, @NotNull @DecimalMin("0") @DecimalMax("366") BigDecimal annualAllocation,
                                @NotNull AccrualMethod accrualMethod, boolean prorateOnJoin,
                                @NotNull @DecimalMin("0") BigDecimal carryForwardMax, @Min(1) @Max(12) Integer carryForwardExpiryMonths,
                                boolean reservePending, boolean allowNegative, @DecimalMin("0.5") BigDecimal maxConsecutiveDays,
                                @Min(0) @Max(365) int minNoticeDays, @DecimalMin("0") BigDecimal documentRequiredAfterDays,
                                boolean allowCancelAfterApproval, boolean countNonWorkingDays, boolean allowBackdated,
                                @Size(max = 1000) String notes) {
        LeavePolicy.Rules rules() {
            return new LeavePolicy.Rules(annualAllocation, accrualMethod, prorateOnJoin, carryForwardMax, carryForwardExpiryMonths,
                    reservePending, allowNegative, maxConsecutiveDays, minNoticeDays, documentRequiredAfterDays,
                    allowCancelAfterApproval, countNonWorkingDays, allowBackdated, notes);
        }
    }

    public record PolicyView(UUID id, UUID leaveTypeId, int versionNo, LocalDate effectiveFrom, LocalDate effectiveTo,
                             LeavePolicy.Rules rules, Instant createdAt) {}

    public record HolidayRequest(@NotNull LocalDate date, @NotBlank @Size(max = 150) String name, @Size(max = 60) String location) {}

    public record CalendarRequest(@NotEmpty Set<DayOfWeek> workingDays, @NotBlank String timezone, long version) {}

    public record CalendarSettingsView(List<String> workingDays, String timezone, long version) {}

    public record SettingsRequest(@Min(1) @Max(720) int approvalSlaHours, @NotNull @DecimalMin("0.5") BigDecimal largeAdjustmentThreshold,
                                  @Min(1024) @Max(6291456) int maxDocumentBytes, long version,
                                  @Min(1) @Max(12) Integer leaveYearStartMonth, @DecimalMin("1") @DecimalMax("24") BigDecimal hoursPerDay,
                                  @Min(7) @Max(366) Integer compOffExpiryDays) {}

    public record SettingsView(int approvalSlaHours, BigDecimal largeAdjustmentThreshold, int maxDocumentBytes, long version,
                               int leaveYearStartMonth, BigDecimal hoursPerDay, int compOffExpiryDays) {
        static SettingsView of(LeaveSettings s) {
            return new SettingsView(s.getApprovalSlaHours(), s.getLargeAdjustmentThreshold(), s.getMaxDocumentBytes(), s.getVersion(),
                    s.getLeaveYearStartMonth(), s.getHoursPerDay(), s.getCompOffExpiryDays());
        }
    }

    public record StaffingRuleRequest(UUID departmentId, @NotNull @DecimalMin("1") @DecimalMax("100") BigDecimal maxAbsentPercent,
                                      @Min(0) Integer minPresent, boolean active) {}

    public record StaffingRuleView(UUID id, UUID departmentId, BigDecimal maxAbsentPercent, Integer minPresent, boolean active) {}

    // ------------------------------------------------------------ types

    @PostMapping("/types")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveCalendarController.LeaveTypeView createType(@Valid @RequestBody TypeRequest body) {
        LeaveType t = config.createType(users.require(Permissions.LEAVE_CONFIG_MANAGE), toInput(body));
        return typeView(t);
    }

    @PutMapping("/types/{id}")
    public LeaveCalendarController.LeaveTypeView updateType(@PathVariable UUID id, @Valid @RequestBody TypeRequest body) {
        LeaveType t = config.updateType(users.require(Permissions.LEAVE_CONFIG_MANAGE), id, toInput(body), body.version() == null ? -1 : body.version());
        return typeView(t);
    }

    // ------------------------------------------------------------ policies

    /** Policy versions are readable by every employee (they are the published rules), editable by HR. */
    @GetMapping("/types/{typeId}/policies")
    public List<PolicyView> policies(@PathVariable UUID typeId) {
        CurrentUser user = users.get();
        types.findByIdAndOrganizationId(typeId, user.organizationId()).orElseThrow(() -> com.hrp.platform.common.ApiException.notFound("Leave type"));
        return policies.findByLeaveTypeIdOrderByVersionNoDesc(typeId).stream().map(LeaveConfigController::policyView).toList();
    }

    @PostMapping("/types/{typeId}/policies")
    @ResponseStatus(HttpStatus.CREATED)
    public PolicyView createPolicy(@PathVariable UUID typeId, @Valid @RequestBody PolicyRequest body) {
        return policyView(config.createPolicyVersion(users.require(Permissions.LEAVE_CONFIG_MANAGE), typeId, body.effectiveFrom(), body.rules()));
    }

    // ------------------------------------------------------------ holidays

    @PostMapping("/holidays")
    @ResponseStatus(HttpStatus.CREATED)
    public LeaveCalendarController.HolidayView addHoliday(@Valid @RequestBody HolidayRequest body) {
        Holiday h = config.addHoliday(users.require(Permissions.LEAVE_CONFIG_MANAGE), body.date(), body.name(), body.location(), false);
        return LeaveCalendarController.HolidayView.of(h);
    }

    @DeleteMapping("/holidays/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteHoliday(@PathVariable UUID id) {
        config.deleteHoliday(users.require(Permissions.LEAVE_CONFIG_MANAGE), id);
    }

    // ------------------------------------------------------------ calendar & settings

    @GetMapping("/calendar")
    public CalendarSettingsView calendarSettings() {
        CurrentUser user = users.get();
        Organization org = organizations.findById(user.organizationId()).orElseThrow();
        return new CalendarSettingsView(org.workingDaySet().stream().sorted().map(Enum::name).toList(), org.getTimezone(), org.getVersion());
    }

    @PutMapping("/calendar")
    public CalendarSettingsView updateCalendar(@Valid @RequestBody CalendarRequest body) {
        Organization org = config.updateWorkingCalendar(users.require(Permissions.LEAVE_CONFIG_MANAGE), body.workingDays(), body.timezone(), body.version());
        return new CalendarSettingsView(org.workingDaySet().stream().sorted().map(Enum::name).toList(), org.getTimezone(), org.getVersion());
    }

    @GetMapping("/settings")
    public SettingsView settings() {
        CurrentUser user = users.require(Permissions.LEAVE_CONFIG_MANAGE);
        return SettingsView.of(config.settings(user.organizationId()));
    }

    @PutMapping("/settings")
    public SettingsView updateSettings(@Valid @RequestBody SettingsRequest body) {
        CurrentUser user = users.require(Permissions.LEAVE_CONFIG_MANAGE);
        LeaveSettings current = config.settings(user.organizationId());
        LeaveSettings s = config.updateSettings(user, body.approvalSlaHours(), body.largeAdjustmentThreshold(), body.maxDocumentBytes(),
                body.leaveYearStartMonth() != null ? body.leaveYearStartMonth() : current.getLeaveYearStartMonth(),
                body.hoursPerDay() != null ? body.hoursPerDay() : current.getHoursPerDay(),
                body.compOffExpiryDays() != null ? body.compOffExpiryDays() : current.getCompOffExpiryDays(), body.version());
        return SettingsView.of(s);
    }

    // ------------------------------------------------------------ staffing rules

    @GetMapping("/staffing-rules")
    public List<StaffingRuleView> staffingRules() {
        CurrentUser user = users.get();
        if (!user.hasAny(Permissions.LEAVE_CONFIG_MANAGE, Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ)) {
            throw com.hrp.platform.common.ApiException.forbidden("You cannot view staffing rules");
        }
        return staffingRules.findByOrganizationId(user.organizationId()).stream()
                .map(r -> new StaffingRuleView(r.getId(), r.getDepartmentId(), r.getMaxAbsentPercent(), r.getMinPresent(), r.isActive())).toList();
    }

    @PostMapping("/staffing-rules")
    @ResponseStatus(HttpStatus.CREATED)
    public StaffingRuleView createRule(@Valid @RequestBody StaffingRuleRequest body) {
        StaffingRule r = config.upsertStaffingRule(users.require(Permissions.LEAVE_CONFIG_MANAGE), null, body.departmentId(),
                body.maxAbsentPercent(), body.minPresent(), body.active());
        return new StaffingRuleView(r.getId(), r.getDepartmentId(), r.getMaxAbsentPercent(), r.getMinPresent(), r.isActive());
    }

    @PutMapping("/staffing-rules/{id}")
    public StaffingRuleView updateRule(@PathVariable UUID id, @Valid @RequestBody StaffingRuleRequest body) {
        StaffingRule r = config.upsertStaffingRule(users.require(Permissions.LEAVE_CONFIG_MANAGE), id, body.departmentId(),
                body.maxAbsentPercent(), body.minPresent(), body.active());
        return new StaffingRuleView(r.getId(), r.getDepartmentId(), r.getMaxAbsentPercent(), r.getMinPresent(), r.isActive());
    }

    @DeleteMapping("/staffing-rules/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRule(@PathVariable UUID id) {
        config.deleteStaffingRule(users.require(Permissions.LEAVE_CONFIG_MANAGE), id);
    }

    private static LeaveConfigService.LeaveTypeInput toInput(TypeRequest b) {
        return new LeaveConfigService.LeaveTypeInput(b.code(), b.name(), b.description(), b.color(), b.allowHalfDay(), b.medical(), b.active(),
                b.paid() == null || b.paid(), b.eligibleGender(), b.generalPurpose() == null || b.generalPurpose(),
                b.allowHourly() != null && b.allowHourly());
    }

    private static LeaveCalendarController.LeaveTypeView typeView(LeaveType t) {
        return new LeaveCalendarController.LeaveTypeView(t.getId(), t.getCode(), t.getName(), t.getDescription(), t.getColor(),
                t.isAllowHalfDay(), t.isMedical(), t.isActive(), t.getVersion(), t.isPaid(), t.getEligibleGender(), t.isGeneralPurpose(),
                t.isAllowHourly());
    }

    static PolicyView policyView(LeavePolicy p) {
        return new PolicyView(p.getId(), p.getLeaveTypeId(), p.getVersionNo(), p.getEffectiveFrom(), p.getEffectiveTo(), p.rules(), p.getCreatedAt());
    }
}
