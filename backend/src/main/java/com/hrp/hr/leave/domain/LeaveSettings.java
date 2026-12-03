package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "leave_settings")
public class LeaveSettings {

    @Id
    @Column(name = "organization_id")
    private UUID organizationId;

    @Column(name = "approval_sla_hours", nullable = false)
    private int approvalSlaHours = 48;

    @Column(name = "large_adjustment_threshold", nullable = false)
    private BigDecimal largeAdjustmentThreshold = new BigDecimal("5");

    @Column(name = "max_document_bytes", nullable = false)
    private int maxDocumentBytes = 5 * 1024 * 1024;

    /** First month of the leave year (1 = January). */
    @Column(name = "leave_year_start_month", nullable = false)
    private int leaveYearStartMonth = 1;

    /** Working hours in a day, for hourly leave. */
    @Column(name = "hours_per_day", nullable = false)
    private BigDecimal hoursPerDay = new BigDecimal("8");

    /** Days after the worked date until unused comp-off lapses. */
    @Column(name = "comp_off_expiry_days", nullable = false)
    private int compOffExpiryDays = 90;

    /** Most work-from-home days per employee per month; null = no limit. */
    @Column(name = "wfh_days_per_month")
    private Integer wfhDaysPerMonth;

    @Version
    private long version;

    protected LeaveSettings() {}

    public LeaveSettings(UUID organizationId) {
        this.organizationId = organizationId;
    }

    public UUID getOrganizationId() { return organizationId; }
    public int getApprovalSlaHours() { return approvalSlaHours; }
    public BigDecimal getLargeAdjustmentThreshold() { return largeAdjustmentThreshold; }
    public int getMaxDocumentBytes() { return maxDocumentBytes; }
    public int getLeaveYearStartMonth() { return leaveYearStartMonth; }
    public BigDecimal getHoursPerDay() { return hoursPerDay; }
    public int getCompOffExpiryDays() { return compOffExpiryDays; }
    public Integer getWfhDaysPerMonth() { return wfhDaysPerMonth; }
    public void setWfhDaysPerMonth(Integer v) { this.wfhDaysPerMonth = v; }

    public void updateLeaveOptions(int leaveYearStartMonth, BigDecimal hoursPerDay, int compOffExpiryDays) {
        this.leaveYearStartMonth = leaveYearStartMonth;
        this.hoursPerDay = hoursPerDay;
        this.compOffExpiryDays = compOffExpiryDays;
    }
    public long getVersion() { return version; }

    public void update(int slaHours, BigDecimal threshold, int maxDocumentBytes) {
        this.approvalSlaHours = slaHours;
        this.largeAdjustmentThreshold = threshold;
        this.maxDocumentBytes = maxDocumentBytes;
    }
}
