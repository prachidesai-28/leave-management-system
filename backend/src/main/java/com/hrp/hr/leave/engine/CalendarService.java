package com.hrp.hr.leave.engine;

import com.hrp.hr.leave.domain.Holiday;
import com.hrp.hr.leave.domain.HolidayRepository;
import com.hrp.platform.org.Organization;
import com.hrp.platform.org.OrganizationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Loads organization calendars and resolves "today" in the organization's timezone. */
@Service
public class CalendarService {

    private final OrganizationRepository organizations;
    private final HolidayRepository holidays;
    private final Clock clock;

    public CalendarService(OrganizationRepository organizations, HolidayRepository holidays, Clock clock) {
        this.organizations = organizations;
        this.holidays = holidays;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public WorkingCalendar calendar(UUID orgId, LocalDate from, LocalDate to) {
        Organization org = organizations.findById(orgId).orElseThrow();
        Map<LocalDate, String> map = new LinkedHashMap<>();
        for (Holiday h : holidays.findByOrganizationIdAndDateBetweenOrderByDate(orgId, from, to)) map.put(h.getDate(), h.getName());
        return new WorkingCalendar(org.zoneId(), org.workingDaySet(), map);
    }

    /** The current date in the organization's timezone (e.g. 23:30 UTC may already be tomorrow in Asia/Kolkata). */
    @Transactional(readOnly = true)
    public LocalDate today(UUID orgId) {
        Organization org = organizations.findById(orgId).orElseThrow();
        return LocalDate.now(clock.withZone(org.zoneId()));
    }
}
