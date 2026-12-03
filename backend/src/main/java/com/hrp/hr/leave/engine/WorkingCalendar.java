package com.hrp.hr.leave.engine;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.Set;

/**
 * Immutable snapshot of an organization's working days, holidays and timezone for a date window.
 * Holidays are those of one work location (organization-wide holidays plus that location's own).
 */
public record WorkingCalendar(ZoneId zone, Set<DayOfWeek> workingDays, Map<LocalDate, String> holidays, LeaveYear leaveYear) {

    public WorkingCalendar(ZoneId zone, Set<DayOfWeek> workingDays, Map<LocalDate, String> holidays) {
        this(zone, workingDays, holidays, LeaveYear.CALENDAR);
    }

    public boolean isWorkingDay(LocalDate date) {
        return workingDays.contains(date.getDayOfWeek()) && !holidays.containsKey(date);
    }

    public boolean isHoliday(LocalDate date) {
        return holidays.containsKey(date);
    }

    public boolean isWeekend(LocalDate date) {
        return !workingDays.contains(date.getDayOfWeek());
    }
}
