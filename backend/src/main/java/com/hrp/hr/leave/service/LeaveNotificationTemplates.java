package com.hrp.hr.leave.service;

import com.hrp.hr.leave.LeaveModule;
import com.hrp.platform.notifications.NotificationTemplate;
import com.hrp.platform.notifications.NotificationTemplateProvider;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class LeaveNotificationTemplates implements NotificationTemplateProvider {

    public static final String SUBMITTED = "leave.request.submitted";
    public static final String APPROVED = "leave.request.approved";
    public static final String REJECTED = "leave.request.rejected";
    public static final String CANCELLED = "leave.request.cancelled";
    public static final String REASSIGNED = "leave.approvals.reassigned";

    @Override
    public List<NotificationTemplate> templates() {
        return List.of(
                new NotificationTemplate(SUBMITTED, LeaveModule.ID, "Leave request from {employee}",
                        "{employee} requested {days} day(s) of {leaveType} from {start} to {end}. It is awaiting your decision."),
                new NotificationTemplate(APPROVED, LeaveModule.ID, "Your {leaveType} request was approved",
                        "Your request for {start} to {end} ({days} day(s)) was approved by {actor}."),
                new NotificationTemplate(REJECTED, LeaveModule.ID, "Your {leaveType} request was not approved",
                        "Your request for {start} to {end} was rejected by {actor}. Reason: {reason}"),
                new NotificationTemplate(CANCELLED, LeaveModule.ID, "Leave request cancelled",
                        "The {leaveType} request of {employee} for {start} to {end} was cancelled by {actor}."),
                new NotificationTemplate(REASSIGNED, LeaveModule.ID, "Pending leave approvals assigned to you",
                        "You are now the approver for {employee}. {count} pending request(s) await your decision."));
    }
}
