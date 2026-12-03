package com.hrp.hr.employees.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "employee_profile")
public class EmployeeProfile {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "user_id")
    private UUID userId;

    @Column(name = "employee_code", nullable = false)
    private String employeeCode;

    @Column(name = "first_name", nullable = false)
    private String firstName;

    @Column(name = "last_name", nullable = false)
    private String lastName;

    @Column(nullable = false)
    private String email;

    @Column(name = "job_title")
    private String jobTitle;

    /** FEMALE, MALE, OTHER or null (not recorded). Used only for leave eligibility. */
    private String gender;

    /** Office or city; location-specific holidays apply only to employees here. Null = none recorded. */
    @Column(name = "work_location")
    private String workLocation;

    @Column(name = "department_id")
    private UUID departmentId;

    @Column(name = "manager_id")
    private UUID managerId;

    @Column(name = "join_date", nullable = false)
    private LocalDate joinDate;

    @Column(name = "exit_date")
    private LocalDate exitDate;

    @Column(nullable = false)
    private String status = "ACTIVE";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Version
    private long version;

    protected EmployeeProfile() {}

    public EmployeeProfile(UUID organizationId, String employeeCode, String firstName, String lastName, String email, LocalDate joinDate) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.employeeCode = employeeCode;
        this.firstName = firstName;
        this.lastName = lastName;
        this.email = email.toLowerCase();
        this.joinDate = joinDate;
    }

    public String fullName() { return firstName + " " + lastName; }

    public boolean isActive() { return "ACTIVE".equals(status); }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public UUID getUserId() { return userId; }
    public String getEmployeeCode() { return employeeCode; }
    public String getFirstName() { return firstName; }
    public String getLastName() { return lastName; }
    public String getEmail() { return email; }
    public String getJobTitle() { return jobTitle; }
    public String getGender() { return gender; }
    public String getWorkLocation() { return workLocation; }
    public UUID getDepartmentId() { return departmentId; }
    public UUID getManagerId() { return managerId; }
    public LocalDate getJoinDate() { return joinDate; }
    public LocalDate getExitDate() { return exitDate; }
    public String getStatus() { return status; }
    public long getVersion() { return version; }

    public void setUserId(UUID userId) { this.userId = userId; touch(); }
    public void setEmployeeCode(String c) { this.employeeCode = c; touch(); }
    public void setFirstName(String v) { this.firstName = v; touch(); }
    public void setLastName(String v) { this.lastName = v; touch(); }
    public void setEmail(String v) { this.email = v.toLowerCase(); touch(); }
    public void setJobTitle(String v) { this.jobTitle = v; touch(); }
    public void setGender(String v) { this.gender = v; touch(); }
    public void setWorkLocation(String v) { this.workLocation = v; touch(); }
    public void setDepartmentId(UUID v) { this.departmentId = v; touch(); }
    public void setManagerId(UUID v) { this.managerId = v; touch(); }
    public void setJoinDate(LocalDate v) { this.joinDate = v; touch(); }
    public void setExitDate(LocalDate v) { this.exitDate = v; touch(); }
    public void setStatus(String v) { this.status = v; touch(); }

    private void touch() { this.updatedAt = Instant.now(); }
}
