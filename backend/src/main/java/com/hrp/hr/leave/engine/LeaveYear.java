package com.hrp.hr.leave.engine;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * The organization's leave year. {@code startMonth} 1 is the calendar year; 4 is April to March.
 * A leave year is labelled by the calendar year it starts in, so with April as the start, 2026 means
 * 1 April 2026 to 31 March 2027. Balances, allocations and carry-forward are all per leave year.
 */
public record LeaveYear(int startMonth) {

    public static final LeaveYear CALENDAR = new LeaveYear(1);

    public LeaveYear {
        if (startMonth < 1 || startMonth > 12) throw new IllegalArgumentException("Leave year start month must be 1-12");
    }

    /** The leave year a date belongs to. */
    public int of(LocalDate date) {
        return date.getMonthValue() >= startMonth ? date.getYear() : date.getYear() - 1;
    }

    public LocalDate start(int year) {
        return LocalDate.of(year, startMonth, 1);
    }

    public LocalDate end(int year) {
        return start(year + 1).minusDays(1);
    }

    public YearMonth firstMonth(int year) {
        return YearMonth.of(year, startMonth);
    }

    public YearMonth lastMonth(int year) {
        return firstMonth(year).plusMonths(11);
    }

    /** 1 for the leave year's first month up to 12 for its last. */
    public int monthIndex(YearMonth month, int year) {
        return (int) (firstMonth(year).until(month, java.time.temporal.ChronoUnit.MONTHS)) + 1;
    }

    /** "2026" for calendar years, "2026-27" otherwise. */
    public String label(int year) {
        return startMonth == 1 ? String.valueOf(year) : year + "-" + String.format("%02d", (year + 1) % 100);
    }

    /** The date to evaluate a balance for a leave year as of today: today, or the year's first/last day. */
    public LocalDate asOf(int year, LocalDate today) {
        int current = of(today);
        if (year == current) return today;
        return year < current ? end(year) : start(year);
    }
}
