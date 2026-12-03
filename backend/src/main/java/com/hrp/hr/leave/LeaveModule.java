package com.hrp.hr.leave;

import com.hrp.platform.modules.HrModule;
import com.hrp.platform.modules.ModuleDescriptor;
import com.hrp.platform.modules.ModuleDescriptor.Dependency;
import com.hrp.platform.modules.ModuleDescriptor.NavigationEntry;
import com.hrp.platform.modules.ModuleDescriptor.PermissionDefinition;
import com.hrp.platform.security.Permissions;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class LeaveModule implements HrModule {

    public static final String ID = "hr.leave";
    public static final String VERSION = "1.0.0";

    private final JdbcTemplate jdbc;

    public LeaveModule(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public ModuleDescriptor descriptor() {
        return new ModuleDescriptor(ID, "Leave Management", VERSION, "v1", ModuleDescriptor.ModuleKind.BUSINESS,
                "Casual, sick and earned leave: policies, ledger-based balances, approvals, calendars, reports, staffing and exceptions.",
                true,
                List.of(new Dependency("platform.identity", ">=1.0.0 <2.0.0"),
                        new Dependency("platform.notifications", ">=1.0.0 <2.0.0"),
                        new Dependency("hr.employees", ">=1.0.0 <2.0.0")),
                List.of(PermissionDefinition.of(Permissions.LEAVE_SELF, "Apply for and manage own leave"),
                        PermissionDefinition.of(Permissions.LEAVE_TEAM_READ, "View leave of the department the user is HR for"),
                        PermissionDefinition.of(Permissions.LEAVE_TEAM_DECIDE, "Approve or reject leave of employees in the HR's department (not other HR staff)"),
                        PermissionDefinition.of(Permissions.LEAVE_ORG_READ, "View leave across the organization"),
                        PermissionDefinition.of(Permissions.LEAVE_ORG_DECIDE, "Approve, reject or cancel any leave in the organization"),
                        PermissionDefinition.of(Permissions.LEAVE_CALENDAR_TEAM, "View the team absence calendar"),
                        PermissionDefinition.of(Permissions.LEAVE_CALENDAR_ORG, "View the organization absence calendar"),
                        PermissionDefinition.of(Permissions.LEAVE_REPORT_TEAM, "Run team leave reports"),
                        PermissionDefinition.of(Permissions.LEAVE_REPORT_ORG, "Run organization leave reports"),
                        PermissionDefinition.of(Permissions.LEAVE_REPORT_EXPORT, "Export leave reports as CSV"),
                        PermissionDefinition.of(Permissions.LEAVE_CONFIG_MANAGE, "Configure leave types, policies, holidays and calendars"),
                        PermissionDefinition.sensitive(Permissions.LEAVE_BALANCE_ADJUST, "Make administrative balance adjustments"),
                        PermissionDefinition.of(Permissions.LEAVE_EXCEPTION_MANAGE, "Review and resolve leave exceptions"),
                        PermissionDefinition.sensitive(Permissions.LEAVE_MEDICAL_READ, "View medical leave reasons and documents")),
                navigation(),
                List.of("/api/v1/leave"),
                List.of("leave.request.submitted", "leave.request.approved", "leave.request.rejected",
                        "leave.request.cancelled", "leave.balance.adjusted"),
                List.of("employee.updated"));
    }

    private static List<NavigationEntry> navigation() {
        List<NavigationEntry> nav = new ArrayList<>();
        nav.add(new NavigationEntry("dashboard", "Dashboard", "/", "LayoutDashboard", "Workspace", 10,
                List.of(Permissions.LEAVE_SELF, Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ)));
        nav.add(new NavigationEntry("my-leave", "My leave", "/leave/requests", "CalendarCheck", "Workspace", 20, List.of(Permissions.LEAVE_SELF)));
        nav.add(new NavigationEntry("calendar", "Calendar", "/leave/calendar", "CalendarDays", "Workspace", 30,
                List.of(Permissions.LEAVE_SELF, Permissions.LEAVE_CALENDAR_TEAM, Permissions.LEAVE_CALENDAR_ORG)));
        nav.add(new NavigationEntry("policies", "Leave policies", "/leave/policies", "BookOpen", "Workspace", 35, List.of(Permissions.LEAVE_SELF)));
        nav.add(new NavigationEntry("comp-off", "Comp-off", "/leave/comp-off", "CalendarPlus", "Workspace", 32, List.of(Permissions.LEAVE_SELF)));
        nav.add(new NavigationEntry("work", "WFH & on duty", "/leave/work", "House", "Workspace", 31, List.of(Permissions.LEAVE_SELF)));
        nav.add(new NavigationEntry("encashment", "Encashment", "/leave/encashment", "Banknote", "Workspace", 33, List.of(Permissions.LEAVE_SELF)));
        nav.add(new NavigationEntry("import", "Import data", "/hr/import", "Upload", "Organization", 540,
                List.of(Permissions.EMPLOYEE_MANAGE, Permissions.LEAVE_BALANCE_ADJUST)));
        nav.add(new NavigationEntry("approvals", "Approve requests", "/leave/approvals", "Inbox", "Manage", 100,
                List.of(Permissions.LEAVE_TEAM_DECIDE, Permissions.LEAVE_ORG_DECIDE)));
        nav.add(new NavigationEntry("staffing", "Coverage", "/leave/staffing", "UsersRound", "Manage", 110,
                List.of(Permissions.LEAVE_TEAM_READ, Permissions.LEAVE_ORG_READ)));
        nav.add(new NavigationEntry("reports", "Reports", "/leave/reports", "BarChart3", "Manage", 120,
                List.of(Permissions.LEAVE_REPORT_TEAM, Permissions.LEAVE_REPORT_ORG)));
        nav.add(new NavigationEntry("exceptions", "Issues to review", "/hr/exceptions", "ShieldAlert", "Organization", 510, List.of(Permissions.LEAVE_EXCEPTION_MANAGE)));
        nav.add(new NavigationEntry("balances", "Leave balances", "/hr/balances", "Scale", "Organization", 520, List.of(Permissions.LEAVE_BALANCE_ADJUST)));
        nav.add(new NavigationEntry("leave-config", "Leave setup", "/hr/leave-setup", "Settings2", "Organization", 530, List.of(Permissions.LEAVE_CONFIG_MANAGE)));
        return nav;
    }

    @Override
    public HrModule.ModuleHealth health() {
        try {
            Integer types = jdbc.queryForObject("select count(*) from leave_type where active", Integer.class);
            return types != null && types > 0 ? ModuleHealth.up() : ModuleHealth.degraded("No active leave types are configured");
        } catch (RuntimeException e) {
            return ModuleHealth.down("Leave tables are not reachable");
        }
    }
}
