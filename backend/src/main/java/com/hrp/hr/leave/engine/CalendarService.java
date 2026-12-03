package com.hrp.hr.leave.engine;

import com.hrp.hr.leave.domain.Holiday;
import com.hrp.hr.leave.domain.HolidayRepository;
import com.hrp.hr.leave.domain.LeaveSettingsRepository;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Loads organization calendars and resolves "today" in the organization's timezone. */
@Service
public class CalendarService {

    private final OrganizationRepository organizations;
    private final HolidayRepository holidays;
    private final LeaveSettingsRepository settings;
    private final Clock clock;

    public CalendarService(OrganizationRepository organizations, HolidayRepository holidays, LeaveSettingsRepository settings, Clock clock) {
        this.organizations = organizations;
        this.holidays = holidays;
        this.settings = settings;
        this.clock = clock;
    }

    /** Organization-wide holidays only (no location-specific ones). */
    @Transactional(readOnly = true)
    public WorkingCalendar calendar(UUID orgId, LocalDate from, LocalDate to) {
        return calendar(orgId, from, to, null);
    }

    /** Organization-wide holidays plus those of {@code location} (case-insensitive; null = none). */
    @Transactional(readOnly = true)
    public WorkingCalendar calendar(UUID orgId, LocalDate from, LocalDate to, String location) {
        Organization org = organizations.findById(orgId).orElseThrow();
        Map<LocalDate, String> map = new LinkedHashMap<>();
        for (Holiday h : holidays.findByOrganizationIdAndDateBetweenOrderByDate(orgId, from, to)) {
            if (appliesTo(h, location)) map.putIfAbsent(h.getDate(), h.getName());
        }
        return new WorkingCalendar(org.zoneId(), org.workingDaySet(), map, leaveYear(orgId));
    }

    public static boolean appliesTo(Holiday h, String location) {
        return h.getLocation() == null || (location != null && h.getLocation().toLowerCase(Locale.ROOT).equals(location.trim().toLowerCase(Locale.ROOT)));
    }

    /** The organization's leave year (calendar year unless HR set another start month). */
    @Transactional(readOnly = true)
    public LeaveYear leaveYear(UUID orgId) {
        return settings.findById(orgId).map(s -> new LeaveYear(s.getLeaveYearStartMonth())).orElse(LeaveYear.CALENDAR);
    }

    /** Working hours in a day, used to convert hourly leave to days. */
    @Transactional(readOnly = true)
    public java.math.BigDecimal hoursPerDay(UUID orgId) {
        return settings.findById(orgId).map(s -> s.getHoursPerDay()).orElse(new java.math.BigDecimal("8"));
    }

    /** The current date in the organization's timezone (e.g. 23:30 UTC may already be tomorrow in Asia/Kolkata). */
    @Transactional(readOnly = true)
    public LocalDate today(UUID orgId) {
        Organization org = organizations.findById(orgId).orElseThrow();
        return LocalDate.now(clock.withZone(org.zoneId()));
    }

    /** The leave year containing today. */
    @Transactional(readOnly = true)
    public int currentLeaveYear(UUID orgId) {
        return leaveYear(orgId).of(today(orgId));
    }
}
