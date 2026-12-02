package com.hrp.hr.employees;

import com.hrp.platform.modules.HrModule;
import com.hrp.platform.modules.ModuleDescriptor;
import com.hrp.platform.modules.ModuleDescriptor.Dependency;
import com.hrp.platform.modules.ModuleDescriptor.NavigationEntry;
import com.hrp.platform.modules.ModuleDescriptor.PermissionDefinition;
import com.hrp.platform.security.Permissions;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class EmployeesModule implements HrModule {

    public static final String ID = "hr.employees";
    public static final String VERSION = "1.0.0";

    @Override
    public ModuleDescriptor descriptor() {
        return new ModuleDescriptor(ID, "Employees & Departments", VERSION, "v1", ModuleDescriptor.ModuleKind.BUSINESS,
                "Employee profiles, departments and reporting lines. Exposes the EmployeeDirectory contract to other modules.",
                true,
                List.of(new Dependency("platform.identity", ">=1.0.0 <2.0.0")),
                List.of(PermissionDefinition.of(Permissions.EMPLOYEE_TEAM_READ, "View employees of the department the user is HR for"),
                        PermissionDefinition.of(Permissions.EMPLOYEE_ORG_READ, "View all employees in the organization"),
                        PermissionDefinition.of(Permissions.EMPLOYEE_MANAGE, "Create and update employees and departments")),
                List.of(new NavigationEntry("employees", "Employees", "/hr/employees", "Users", "Manage", 130,
                        List.of(Permissions.EMPLOYEE_TEAM_READ, Permissions.EMPLOYEE_ORG_READ, Permissions.EMPLOYEE_MANAGE))),
                List.of("/api/v1/employees", "/api/v1/departments", "/api/v1/hr-appointments"),
                List.of("employee.created", "employee.updated"),
                List.of());
    }
}
