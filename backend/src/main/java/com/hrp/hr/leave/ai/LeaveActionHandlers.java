package com.hrp.hr.leave.ai;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.domain.Holiday;
import com.hrp.hr.leave.domain.HolidayRepository;
import com.hrp.hr.leave.domain.LeaveType;
import com.hrp.hr.leave.domain.LeaveTypeRepository;
import com.hrp.hr.leave.engine.CalendarService;
import com.hrp.hr.leave.service.BalanceLedgerService;
import com.hrp.hr.leave.service.LeaveConfigService;
import com.hrp.platform.ai.actions.AiActionHandler;
import com.hrp.platform.audit.AuditService;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.notifications.NotificationService;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

/** Execution of AI-prepared actions through the normal leave and notification services. */
@Configuration
public class LeaveActionHandlers {

    public static final String CREATE_HOLIDAY = "CREATE_HOLIDAY";
    public static final String ADJUST_BALANCE = "ADJUST_BALANCE";
    public static final String SEND_NOTIFICATION = "SEND_NOTIFICATION";

    private final LeaveConfigService config;
    private final HolidayRepository holidays;
    private final BalanceLedgerService ledger;
    private final LeaveTypeRepository types;
    private final EmployeeDirectory directory;
    private final NotificationService notifications;
    private final CalendarService calendars;
    private final AuditService audit;

    public LeaveActionHandlers(LeaveConfigService config, HolidayRepository holidays, BalanceLedgerService ledger, LeaveTypeRepository types,
                               EmployeeDirectory directory, NotificationService notifications, CalendarService calendars, AuditService audit) {
        this.config = config;
        this.holidays = holidays;
        this.ledger = ledger;
        this.types = types;
        this.directory = directory;
        this.notifications = notifications;
        this.calendars = calendars;
        this.audit = audit;
    }

    private static String s(Map<String, Object> p, String k) {
        Object v = p.get(k);
        if (v == null) throw ApiException.badRequest("INVALID_PROPOSAL", "Missing " + k);
        return v.toString();
    }

    @Bean
    public AiActionHandler createHolidayHandler() {
        return new AiActionHandler() {
            public String actionType() { return CREATE_HOLIDAY; }
            public String requiredPermission() { return Permissions.LEAVE_CONFIG_MANAGE; }

            public Prepared prepare(CurrentUser user, Map<String, Object> p) {
                LocalDate date = LocalDate.parse(s(p, "date"));
                String name = s(p, "name");
                if (holidays.existsByOrganizationIdAndDate(user.organizationId(), date)) {
                    throw ApiException.conflict("HOLIDAY_EXISTS", "A holiday already exists on " + date);
                }
                Map<String, Object> preview = new LinkedHashMap<>();
                preview.put("Action", "Create public holiday");
                preview.put("Date", date + " (" + date.getDayOfWeek().toString().charAt(0) + date.getDayOfWeek().toString().substring(1).toLowerCase() + ")");
                preview.put("Name", name);
                preview.put("Effect", "Not charged in new leave calculations; pending requests are recalculated at approval");
                return new Prepared("Add holiday \"" + name + "\" on " + date, preview, 1);
            }

            public Map<String, Object> execute(CurrentUser user, Map<String, Object> p) {
                Holiday h = config.addHoliday(user, LocalDate.parse(s(p, "date")), s(p, "name"), true);
                return Map.of("holidayId", h.getId().toString());
            }
        };
    }

    @Bean
    public AiActionHandler adjustBalanceHandler() {
        return new AiActionHandler() {
            public String actionType() { return ADJUST_BALANCE; }
            public String requiredPermission() { return Permissions.LEAVE_BALANCE_ADJUST; }

            public Prepared prepare(CurrentUser user, Map<String, Object> p) {
                UUID empId = UUID.fromString(s(p, "employeeId"));
                EmployeeRef e = directory.find(user.organizationId(), empId).orElseThrow(() -> ApiException.notFound("Employee"));
                if (empId.equals(user.employeeId())) throw ApiException.forbidden("You cannot adjust your own leave balance");
                LeaveType t = types.findByIdAndOrganizationId(UUID.fromString(s(p, "leaveTypeId")), user.organizationId())
                        .orElseThrow(() -> ApiException.notFound("Leave type"));
                BigDecimal amount = new BigDecimal(s(p, "amount"));
                int year = Integer.parseInt(s(p, "year"));
                if (amount.signum() == 0 || amount.remainder(new BigDecimal("0.5")).signum() != 0) {
                    throw ApiException.badRequest("INVALID_AMOUNT", "Adjustments must be non-zero half-day steps");
                }
                LocalDate today = calendars.today(user.organizationId());
                BigDecimal current = ledger.balancesFor(user.organizationId(), empId, year, calendars.leaveYear(user.organizationId()).asOf(year, today))
                        .stream().filter(b -> b.leaveTypeId().equals(t.getId())).findFirst().map(BalanceLedgerService.BalanceView::available).orElse(BigDecimal.ZERO);
                Map<String, Object> preview = new LinkedHashMap<>();
                preview.put("Action", "Balance adjustment");
                preview.put("Employee", e.fullName() + " (" + e.employeeCode() + ")");
                preview.put("Leave type / year", t.getCode() + " " + year);
                preview.put("Change", (amount.signum() > 0 ? "+" : "") + amount.stripTrailingZeros().toPlainString() + " day(s)");
                preview.put("Available now → after", current.stripTrailingZeros().toPlainString() + " → " + current.add(amount).stripTrailingZeros().toPlainString());
                preview.put("Reason", s(p, "reason"));
                return new Prepared("Adjust " + e.fullName() + "'s " + t.getCode() + " " + year + " balance by " + amount.stripTrailingZeros().toPlainString(), preview, 1);
            }

            public Map<String, Object> execute(CurrentUser user, Map<String, Object> p) {
                BalanceLedgerService.BalanceView v = ledger.adjust(user, UUID.fromString(s(p, "employeeId")), UUID.fromString(s(p, "leaveTypeId")),
                        Integer.parseInt(s(p, "year")), new BigDecimal(s(p, "amount")), s(p, "reason"), "ai:" + UUID.randomUUID(), true);
                return Map.of("availableAfter", v.available().toPlainString());
            }
        };
    }

    @Bean
    public AiActionHandler sendNotificationHandler() {
        return new AiActionHandler() {
            public String actionType() { return SEND_NOTIFICATION; }
            public String requiredPermission() { return Permissions.NOTIFICATION_SEND; }

            private List<EmployeeRef> recipients(CurrentUser user, Map<String, Object> p) {
                String audience = s(p, "audience");
                List<EmployeeRef> all = directory.all(user.organizationId(), true);
                List<EmployeeRef> list = switch (audience) {
                    case "EMPLOYEE" -> all.stream().filter(e -> e.id().toString().equals(s(p, "targetId"))).toList();
                    case "DEPARTMENT" -> all.stream().filter(e -> e.departmentId() != null && e.departmentId().toString().equals(s(p, "targetId"))).toList();
                    case "ORGANIZATION" -> all;
                    default -> throw ApiException.badRequest("INVALID_PROPOSAL", "Unknown audience");
                };
                return list.stream().filter(e -> e.userId() != null).toList();
            }

            public Prepared prepare(CurrentUser user, Map<String, Object> p) {
                List<EmployeeRef> to = recipients(user, p);
                if (to.isEmpty()) throw ApiException.unprocessable("NO_RECIPIENTS", "No active employees with accounts match this audience");
                Map<String, Object> preview = new LinkedHashMap<>();
                preview.put("Action", "Send in-app notification");
                preview.put("Recipients", to.size() <= 5 ? String.join(", ", to.stream().map(EmployeeRef::fullName).toList()) : to.size() + " employees");
                preview.put("Title", s(p, "title"));
                preview.put("Message", s(p, "body"));
                return new Prepared("Send \"" + s(p, "title") + "\" to " + to.size() + " recipient(s)", preview, to.size());
            }

            public Map<String, Object> execute(CurrentUser user, Map<String, Object> p) {
                List<EmployeeRef> to = recipients(user, p);
                String batch = UUID.randomUUID().toString();
                int sent = 0;
                for (EmployeeRef e : to) {
                    if (notifications.notifyText(user.organizationId(), e.userId(), s(p, "title"), s(p, "body"), null, "ai-notice:" + batch + ":" + e.userId())) sent++;
                }
                audit.recordAiAssisted(user, "notification.sent", "notification_batch", batch, Map.of("recipients", sent));
                return Map.of("sent", sent);
            }
        };
    }

    static void requireConfirm(CurrentUser user) {
        CurrentUserProvider.require(user, Permissions.AI_ACTION_CONFIRM);
    }
}
