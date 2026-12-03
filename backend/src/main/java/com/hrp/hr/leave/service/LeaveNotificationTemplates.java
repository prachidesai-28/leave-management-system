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
    public static final String STEP_APPROVED = "leave.request.step_approved";
    public static final String AWAITING_STEP = "leave.request.awaiting_step";
    public static final String COMP_OFF_REQUESTED = "leave.comp_off.requested";
    public static final String COMP_OFF_APPROVED = "leave.comp_off.approved";
    public static final String COMP_OFF_REJECTED = "leave.comp_off.rejected";
    public static final String ENCASHMENT_REQUESTED = "leave.encashment.requested";
    public static final String ENCASHMENT_APPROVED = "leave.encashment.approved";
    public static final String ENCASHMENT_REJECTED = "leave.encashment.rejected";
    public static final String WORK_REQUESTED = "leave.work.requested";
    public static final String WORK_APPROVED = "leave.work.approved";
    public static final String WORK_REJECTED = "leave.work.rejected";
    public static final String SUBMITTED_FYI = "leave.request.submitted_fyi";

    @Override
    public List<NotificationTemplate> templates() {
        return List.of(
                new NotificationTemplate(SUBMITTED_FYI, LeaveModule.ID, "New leave request: {employee}",
                        "{employee} requested {days} day(s) of {leaveType} from {start} to {end}. It is now waiting for {waitingFor}."),
                new NotificationTemplate(SUBMITTED, LeaveModule.ID, "Leave request from {employee}",
                        "{employee} requested {days} day(s) of {leaveType} from {start} to {end}. It is awaiting your decision."),
                new NotificationTemplate(APPROVED, LeaveModule.ID, "Your {leaveType} request was approved",
                        "Your request for {start} to {end} ({days} day(s)) was approved by {actor}."),
                new NotificationTemplate(REJECTED, LeaveModule.ID, "Your {leaveType} request was not approved",
                        "Your request for {start} to {end} was rejected by {actor}. Reason: {reason}"),
                new NotificationTemplate(CANCELLED, LeaveModule.ID, "Leave request cancelled",
                        "The {leaveType} request of {employee} for {start} to {end} was cancelled by {actor}."),
                new NotificationTemplate(STEP_APPROVED, LeaveModule.ID, "Your {leaveType} request passed step {step} of {steps}",
                        "{actor} approved your request for {start} to {end}. It now waits for {next}."),
                new NotificationTemplate(AWAITING_STEP, LeaveModule.ID, "Leave request from {employee} needs your approval",
                        "{employee}'s {days} day(s) of {leaveType} ({start} to {end}) passed the earlier approval and now await your decision (step {step} of {steps})."),
                new NotificationTemplate(COMP_OFF_REQUESTED, LeaveModule.ID, "Comp-off claim from {employee}",
                        "{employee} worked on {date} and claims {days} day(s) of comp-off. It is awaiting your decision."),
                new NotificationTemplate(COMP_OFF_APPROVED, LeaveModule.ID, "Your comp-off for {date} was approved",
                        "{actor} approved {days} day(s) of comp-off. Use it by {expires}; unused comp-off lapses after that."),
                new NotificationTemplate(COMP_OFF_REJECTED, LeaveModule.ID, "Your comp-off for {date} was not approved",
                        "{actor} rejected your comp-off claim. Reason: {reason}"),
                new NotificationTemplate(ENCASHMENT_REQUESTED, LeaveModule.ID, "Leave encashment request from {employee}",
                        "{employee} asks to encash {days} day(s) of {type}. It is awaiting your decision."),
                new NotificationTemplate(ENCASHMENT_APPROVED, LeaveModule.ID, "Your encashment of {days} day(s) was approved",
                        "{actor} approved encashing {days} day(s) of {type}. The days were taken from your balance and go to payroll."),
                new NotificationTemplate(ENCASHMENT_REJECTED, LeaveModule.ID, "Your encashment request was not approved",
                        "{actor} rejected encashing {days} day(s) of {type}. Reason: {reason}"),
                new NotificationTemplate(WORK_REQUESTED, LeaveModule.ID, "{employee} asks to {kind}",
                        "{employee} asks to {kind} from {start} to {end} ({days} working day(s)). It is awaiting your decision."),
                new NotificationTemplate(WORK_APPROVED, LeaveModule.ID, "Your {kind} request was approved",
                        "{actor} approved your {kind} request for {start} to {end}."),
                new NotificationTemplate(WORK_REJECTED, LeaveModule.ID, "Your {kind} request was not approved",
                        "{actor} rejected your {kind} request for {start} to {end}. Reason: {reason}"),
                new NotificationTemplate(REASSIGNED, LeaveModule.ID, "Pending leave approvals assigned to you",
                        "You are now the approver for {employee}. {count} pending request(s) await your decision."));
    }
}
