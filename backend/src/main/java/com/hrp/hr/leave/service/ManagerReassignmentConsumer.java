package com.hrp.hr.leave.service;

import com.hrp.hr.employees.api.EmployeeDirectory;
import com.hrp.hr.employees.api.EmployeeDirectory.EmployeeRef;
import com.hrp.hr.leave.LeaveModule;
import com.hrp.hr.leave.domain.LeaveRequest;
import com.hrp.hr.leave.domain.LeaveRequestRepository;
import com.hrp.hr.leave.domain.LeaveStatus;
import com.hrp.platform.events.EventConsumer;
import com.hrp.platform.events.EventEnvelope;
import com.hrp.platform.notifications.NotificationService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Consumes employee.updated from hr.employees. When a manager is reassigned, pending requests
 * automatically route to the new manager (approvers are resolved at decision time); this consumer
 * tells the new manager about them. Idempotent through the notification dedupe key.
 */
@Component
public class ManagerReassignmentConsumer implements EventConsumer {

    private final EmployeeDirectory directory;
    private final LeaveRequestRepository requests;
    private final NotificationService notifications;

    public ManagerReassignmentConsumer(EmployeeDirectory directory, LeaveRequestRepository requests, NotificationService notifications) {
        this.directory = directory;
        this.requests = requests;
        this.notifications = notifications;
    }

    @Override
    public String consumerId() { return LeaveModule.ID + ":manager-reassignment"; }

    @Override
    public String moduleId() { return LeaveModule.ID; }

    @Override
    public Set<String> eventTypes() { return Set.of("employee.updated"); }

    @Override
    public void handle(EventEnvelope event) {
        if (event.version() != 1 || !event.payload().containsKey("previousManagerId")) return;
        Object managerId = event.payload().get("managerId");
        if (managerId == null) return;
        UUID orgId = event.organizationId();
        UUID employeeId = UUID.fromString((String) event.payload().get("employeeId"));
        EmployeeRef emp = directory.find(orgId, employeeId).orElse(null);
        EmployeeRef manager = directory.find(orgId, UUID.fromString((String) managerId)).orElse(null);
        if (emp == null || manager == null || manager.userId() == null) return;
        List<LeaveRequest> pending = requests.findByOrganizationIdAndStatusOrderBySubmittedAtAsc(orgId, LeaveStatus.PENDING)
                .stream().filter(r -> r.getEmployeeId().equals(employeeId)).toList();
        if (pending.isEmpty()) return;
        notifications.notify(orgId, manager.userId(), LeaveNotificationTemplates.REASSIGNED,
                Map.of("employee", emp.fullName(), "count", pending.size()), "/leave/approvals",
                "leave-reassigned:" + event.eventId());
    }
}
