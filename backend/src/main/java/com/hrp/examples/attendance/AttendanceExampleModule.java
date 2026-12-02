package com.hrp.examples.attendance;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.hrp.platform.common.ApiException;
import com.hrp.platform.events.EventConsumer;
import com.hrp.platform.events.EventEnvelope;
import com.hrp.platform.modules.HrModule;
import com.hrp.platform.modules.ModuleDescriptor;
import com.hrp.platform.reporting.ReportParams;
import com.hrp.platform.reporting.ReportProvider;
import com.hrp.platform.reporting.ReportResult;
import com.hrp.platform.security.CurrentUser;
import com.hrp.platform.security.CurrentUserProvider;
import com.hrp.platform.security.Permissions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

/**
 * REFERENCE EXAMPLE - not a production attendance system.
 *
 * <p>Demonstrates how a future module plugs into the platform without touching other modules:
 * it declares a descriptor (permissions, navigation-free, API prefix), owns its own table
 * (migration V9_0), consumes versioned leave events through the event bus (never reading leave tables),
 * handles duplicates idempotently, and registers a report provider. It is installed but inactive by default.
 */
@Configuration
public class AttendanceExampleModule {

    public static final String ID = "examples.attendance";

    @Bean
    public HrModule attendanceModule() {
        return () -> new ModuleDescriptor(ID, "Attendance (reference example)", "0.1.0", "v1", ModuleDescriptor.ModuleKind.EXAMPLE,
                "Reference integration: projects approved leave events into authorized-absence records. Not a complete attendance product.",
                false,
                List.of(new ModuleDescriptor.Dependency("platform.identity", ">=1.0.0 <2.0.0"),
                        new ModuleDescriptor.Dependency("hr.leave", ">=1.0.0 <2.0.0")),
                List.of(ModuleDescriptor.PermissionDefinition.of(Permissions.ATTENDANCE_READ, "Read authorized-absence records (example module)")),
                List.of(),
                List.of("/api/v1/attendance"),
                List.of(),
                List.of("leave.request.approved", "leave.request.cancelled"));
    }

    /** Idempotent consumer: a replayed event is detected via attendance_processed_event and ignored. */
    @Bean
    public EventConsumer attendanceLeaveProjector(JdbcTemplate jdbc) {
        return new EventConsumer() {
            public String consumerId() { return ID + ":leave-absence-projector"; }
            public String moduleId() { return ID; }
            public Set<String> eventTypes() { return Set.of("leave.request.approved", "leave.request.cancelled"); }

            @SuppressWarnings("unchecked")
            public void handle(EventEnvelope e) {
                if (e.version() != 1) throw new IllegalStateException("Unsupported event version " + e.version());
                int fresh = jdbc.update("insert into attendance_processed_event (event_id) values (?) on conflict do nothing", e.eventId());
                if (fresh == 0) return;
                UUID requestId = UUID.fromString((String) e.payload().get("requestId"));
                if (e.type().equals("leave.request.cancelled")) {
                    jdbc.update("delete from attendance_authorized_absence where leave_request_id = ?", requestId);
                    return;
                }
                UUID employeeId = UUID.fromString((String) e.payload().get("employeeId"));
                List<Map<String, String>> days = (List<Map<String, String>>) e.payload().getOrDefault("absenceDays", List.of());
                for (Map<String, String> d : days) {
                    jdbc.update("""
                            insert into attendance_authorized_absence (id, organization_id, employee_id, absence_date, portion, leave_request_id, source_event_id)
                            values (?,?,?,?,?,?,?) on conflict (leave_request_id, absence_date) do nothing""",
                            UUID.randomUUID(), e.organizationId(), employeeId, Date.valueOf(LocalDate.parse(d.get("date"))), d.get("portion"), requestId, e.eventId());
                }
            }
        };
    }

    @Bean
    public ReportProvider attendanceAbsenceReport(JdbcTemplate jdbc) {
        return new ReportProvider() {
            public String id() { return "attendance.authorized.absences"; }
            public String moduleId() { return ID; }
            public String title() { return "Authorized absences (attendance example)"; }
            public String description() { return "Days projected from approved leave events by the example attendance module."; }
            public List<String> anyPermission() { return List.of(Permissions.ATTENDANCE_READ); }
            public List<String> parameters() { return List.of("from", "to"); }

            public ReportResult run(CurrentUser user, ReportParams raw) {
                ReportParams p = raw.validated(LocalDate.now().withDayOfMonth(1), LocalDate.now().plusMonths(1));
                List<Map<String, Object>> rows = jdbc.queryForList("""
                        select absence_date::text as date, portion, count(*) as employees from attendance_authorized_absence
                        where organization_id = ? and absence_date between ? and ? group by absence_date, portion order by absence_date""",
                        user.organizationId(), Date.valueOf(p.from()), Date.valueOf(p.to()));
                return new ReportResult(id(), title(), Map.of("from", p.from().toString(), "to", p.to().toString()), Map.of(),
                        List.of(ReportResult.Column.date("date", "Date"), ReportResult.Column.text("portion", "Portion"),
                                ReportResult.Column.number("employees", "Employees absent")),
                        rows, Map.of(), null, List.of("Reference example: data comes only from leave events received while the module was active."), Instant.now());
            }
        };
    }

    @RestController
    @RequestMapping("/api/v1/attendance")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class AttendanceController {
        private final JdbcTemplate jdbc;
        private final CurrentUserProvider users;

        public AttendanceController(JdbcTemplate jdbc, CurrentUserProvider users) {
            this.jdbc = jdbc;
            this.users = users;
        }

        @GetMapping("/absences")
        public List<Map<String, Object>> absences(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
            CurrentUser user = users.require(Permissions.ATTENDANCE_READ);
            if (to.isBefore(from) || from.plusDays(93).isBefore(to)) throw ApiException.badRequest("INVALID_RANGE", "Choose up to 93 days");
            return jdbc.queryForList("""
                    select employee_id, absence_date::text as date, portion, leave_request_id from attendance_authorized_absence
                    where organization_id = ? and absence_date between ? and ? order by absence_date""",
                    user.organizationId(), Date.valueOf(from), Date.valueOf(to));
        }
    }
}
