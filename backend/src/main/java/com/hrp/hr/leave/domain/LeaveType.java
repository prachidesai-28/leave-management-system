package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "leave_type")
public class LeaveType {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(nullable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    private String description;

    @Column(nullable = false)
    private String color;

    @Column(name = "allow_half_day", nullable = false)
    private boolean allowHalfDay = true;

    /** Medical leave: reasons and documents are restricted to the employee and holders of leave.medical.read. */
    @Column(nullable = false)
    private boolean medical;

    @Column(nullable = false)
    private boolean active = true;

    /** Unpaid leave (Leave Without Pay): days reduce salary instead of a balance. */
    @Column(nullable = false)
    private boolean paid = true;

    /** ANY, FEMALE or MALE. */
    @Column(name = "eligible_gender", nullable = false)
    private String eligibleGender = "ANY";

    /** False for special leave (maternity, bereavement, marriage...): only for its event, never suggested automatically. */
    @Column(name = "general_purpose", nullable = false)
    private boolean generalPurpose = true;

    /** Can be taken by the hour (short leave), charged as hours / hours per day. */
    @Column(name = "allow_hourly", nullable = false)
    private boolean allowHourly;

    /** Unused days can be converted to pay (encashment), within the limits below. */
    @Column(nullable = false)
    private boolean encashable;

    /** Most days one employee can encash per leave year; null = no cap. */
    @Column(name = "encash_max_days")
    private java.math.BigDecimal encashMaxDays;

    /** Days that must remain in the balance after encashment. */
    @Column(name = "encash_min_balance", nullable = false)
    private java.math.BigDecimal encashMinBalance = java.math.BigDecimal.ZERO;

    @Version
    private long version;

    protected LeaveType() {}

    public LeaveType(UUID organizationId, String code, String name, String color, boolean medical) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.code = code;
        this.name = name;
        this.color = color;
        this.medical = medical;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public String getCode() { return code; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getColor() { return color; }
    public boolean isAllowHalfDay() { return allowHalfDay; }
    public boolean isMedical() { return medical; }
    public boolean isActive() { return active; }
    public boolean isPaid() { return paid; }
    public String getEligibleGender() { return eligibleGender; }
    public boolean isGeneralPurpose() { return generalPurpose; }
    public boolean isAllowHourly() { return allowHourly; }
    public boolean isEncashable() { return encashable; }
    public java.math.BigDecimal getEncashMaxDays() { return encashMaxDays; }
    public java.math.BigDecimal getEncashMinBalance() { return encashMinBalance; }

    public void setEncashment(boolean encashable, java.math.BigDecimal maxDays, java.math.BigDecimal minBalance) {
        this.encashable = encashable;
        this.encashMaxDays = maxDays;
        this.encashMinBalance = minBalance == null ? java.math.BigDecimal.ZERO : minBalance;
    }

    /** An employee whose gender is not recorded stays eligible; HR decides at approval. */
    public boolean eligibleFor(String gender) {
        return "ANY".equals(eligibleGender) || gender == null || "OTHER".equals(gender) || eligibleGender.equals(gender);
    }
    public long getVersion() { return version; }

    public void setName(String name) { this.name = name; }
    public void setDescription(String description) { this.description = description; }
    public void setColor(String color) { this.color = color; }
    public void setAllowHalfDay(boolean allowHalfDay) { this.allowHalfDay = allowHalfDay; }
    public void setMedical(boolean medical) { this.medical = medical; }
    public void setActive(boolean active) { this.active = active; }
    public void setPaid(boolean paid) { this.paid = paid; }
    public void setGeneralPurpose(boolean generalPurpose) { this.generalPurpose = generalPurpose; }
    public void setAllowHourly(boolean allowHourly) { this.allowHourly = allowHourly; }
    public void setEligibleGender(String eligibleGender) { this.eligibleGender = eligibleGender == null ? "ANY" : eligibleGender; }
}
