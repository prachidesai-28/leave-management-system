package com.hrp.hr.leave.domain;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "holiday")
public class Holiday {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "holiday_date", nullable = false)
    private LocalDate date;

    @Column(nullable = false)
    private String name;

    /** Work location this holiday applies to; null = every location. */
    private String location;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected Holiday() {}

    public Holiday(UUID organizationId, LocalDate date, String name) {
        this(organizationId, date, name, null);
    }

    public Holiday(UUID organizationId, LocalDate date, String name, String location) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.date = date;
        this.name = name;
        this.location = location;
    }

    public UUID getId() { return id; }
    public UUID getOrganizationId() { return organizationId; }
    public LocalDate getDate() { return date; }
    public String getName() { return name; }
    public String getLocation() { return location; }
}
