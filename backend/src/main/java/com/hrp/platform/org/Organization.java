package com.hrp.platform.org;

import jakarta.persistence.*;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Entity
@Table(name = "organization")
public class Organization {

    @Id
    private UUID id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true)
    private String slug;

    @Column(nullable = false)
    private String timezone;

    @Column(name = "working_days", nullable = false)
    private String workingDays;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Version
    private long version;

    protected Organization() {}

    public Organization(UUID id, String name, String slug, String timezone) {
        this.id = id;
        this.name = name;
        this.slug = slug;
        this.timezone = timezone;
        this.workingDays = "MONDAY,TUESDAY,WEDNESDAY,THURSDAY,FRIDAY";
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getTimezone() { return timezone; }
    public long getVersion() { return version; }

    public void setName(String name) { this.name = name; }

    public ZoneId zoneId() {
        return ZoneId.of(timezone);
    }

    public void setTimezone(String timezone) {
        ZoneId.of(timezone); // validates
        this.timezone = timezone;
    }

    public Set<DayOfWeek> workingDaySet() {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        Arrays.stream(workingDays.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .map(DayOfWeek::valueOf).forEach(days::add);
        return days;
    }

    public void setWorkingDays(Set<DayOfWeek> days) {
        if (days == null || days.isEmpty()) throw new IllegalArgumentException("At least one working day is required");
        this.workingDays = days.stream().sorted().map(DayOfWeek::name).collect(Collectors.joining(","));
    }
}
