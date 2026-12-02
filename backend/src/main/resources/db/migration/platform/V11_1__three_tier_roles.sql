-- Three tiers: Employee -> department HR -> Super Admin.
-- HR monitors its department, runs reports and approves employee leave there. Everything else
-- (policies, balances, employees, AI, modules, users) belongs to the Super Admin.
UPDATE role SET name = 'Super Admin',
    description = 'Full control: all departments, HR appointments, approvals of HR leave, policies and AI settings'
WHERE code = 'PLATFORM_ADMIN';
UPDATE role SET name = 'Department HR',
    description = 'Monitors one department, runs its reports and approves its employees'' leave'
WHERE code = 'HR_ADMIN';
UPDATE role SET name = 'Manager (retired)',
    description = 'No longer used: leave approvals go to the department HR'
WHERE code = 'MANAGER';

DELETE FROM role_permission WHERE role_code IN ('MANAGER', 'HR_ADMIN', 'PLATFORM_ADMIN');
DELETE FROM user_role WHERE role_code = 'MANAGER';

INSERT INTO role_permission (role_code, permission_code) VALUES
 ('HR_ADMIN','employee.team.read'),
 ('HR_ADMIN','leave.team.read'),
 ('HR_ADMIN','leave.team.decide'),
 ('HR_ADMIN','leave.calendar.team'),
 ('HR_ADMIN','leave.report.team'),
 ('HR_ADMIN','leave.report.export'),
 ('HR_ADMIN','leave.medical.read'),
 ('PLATFORM_ADMIN','ai.assistant.use'),
 ('PLATFORM_ADMIN','notification.self'),
 ('PLATFORM_ADMIN','notification.send'),
 ('PLATFORM_ADMIN','employee.org.read'),
 ('PLATFORM_ADMIN','employee.manage'),
 ('PLATFORM_ADMIN','leave.org.read'),
 ('PLATFORM_ADMIN','leave.org.decide'),
 ('PLATFORM_ADMIN','leave.calendar.org'),
 ('PLATFORM_ADMIN','leave.report.org'),
 ('PLATFORM_ADMIN','leave.report.export'),
 ('PLATFORM_ADMIN','leave.config.manage'),
 ('PLATFORM_ADMIN','leave.balance.adjust'),
 ('PLATFORM_ADMIN','leave.exception.manage'),
 ('PLATFORM_ADMIN','leave.medical.read'),
 ('PLATFORM_ADMIN','audit.read'),
 ('PLATFORM_ADMIN','ai.hr.tools'),
 ('PLATFORM_ADMIN','ai.action.confirm'),
 ('PLATFORM_ADMIN','ai.features.manage'),
 ('PLATFORM_ADMIN','ai.provider.manage'),
 ('PLATFORM_ADMIN','ai.usage.read'),
 ('PLATFORM_ADMIN','attendance.read'),
 ('PLATFORM_ADMIN','module.manage'),
 ('PLATFORM_ADMIN','integration.manage'),
 ('PLATFORM_ADMIN','platform.health.read'),
 ('PLATFORM_ADMIN','platform.users.manage');
