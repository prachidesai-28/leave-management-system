package com.hrp.hr.leave.engine;

import com.hrp.hr.leave.domain.DayPortion;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Deterministic chargeable-day calculation. Pure function of its inputs: no I/O, no clock.
 * This is the single source of truth for leave durations; AI features call it, never replace it.
 *
 * <p>Portion rules:
 * <ul>
 *   <li>Single day: startPortion is FULL, FIRST_HALF or SECOND_HALF and endPortion must equal it.</li>
 *   <li>Multiple days: startPortion is FULL or SECOND_HALF (leave starts after lunch);
 *       endPortion is FULL or FIRST_HALF (leave ends at lunch). Anything else is non-contiguous.</li>
 * </ul>
 * Non-working days (weekends and holidays) are not charged unless {@code countNonWorkingDays}.
 */
public final class LeaveCalculator {

    public static final BigDecimal HALF = new BigDecimal("0.5");
    public static final BigDecimal ONE = new BigDecimal("1.0");
    public static final int MAX_SPAN_DAYS = 366;

    private LeaveCalculator() {}

    public enum DayKind { WORKING, WEEKEND, HOLIDAY }

    /** Occupation of one calendar date: which halves are taken and how much is charged. */
    public record DayCharge(LocalDate date, boolean firstHalf, boolean secondHalf, DayKind kind, String holidayName, BigDecimal charged) {}

    public record Calculation(BigDecimal chargeableDays, Map<Integer, BigDecimal> byYear, List<DayCharge> days,
                              int calendarDays, int nonWorkingDaysExcluded, List<String> holidaysExcluded) {}

    public static Optional<String> validatePortions(LocalDate start, LocalDate end, DayPortion startPortion, DayPortion endPortion) {
        if (start == null || end == null) return Optional.of("Start and end dates are required");
        if (end.isBefore(start)) return Optional.of("End date cannot be before start date");
        if (ChronoUnit.DAYS.between(start, end) + 1 > MAX_SPAN_DAYS) return Optional.of("A single request cannot span more than " + MAX_SPAN_DAYS + " days");
        if (start.equals(end)) {
            if (startPortion != endPortion) return Optional.of("For a single-day request, choose one portion (full day, first half or second half)");
        } else {
            if (startPortion == DayPortion.FIRST_HALF) return Optional.of("A multi-day request can only start with a full day or the second half");
            if (endPortion == DayPortion.SECOND_HALF) return Optional.of("A multi-day request can only end with a full day or the first half");
        }
        return Optional.empty();
    }

    public static Calculation calculate(LocalDate start, LocalDate end, DayPortion startPortion, DayPortion endPortion,
                                        WorkingCalendar calendar, boolean countNonWorkingDays) {
        validatePortions(start, end, startPortion, endPortion).ifPresent(msg -> { throw new IllegalArgumentException(msg); });
        List<DayCharge> days = new ArrayList<>();
        Map<Integer, BigDecimal> byYear = new TreeMap<>();
        BigDecimal total = BigDecimal.ZERO;
        int excluded = 0;
        List<String> holidaysExcluded = new ArrayList<>();

        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            boolean first = true, second = true;
            if (start.equals(end)) {
                first = startPortion != DayPortion.SECOND_HALF;
                second = startPortion != DayPortion.FIRST_HALF;
            } else if (d.equals(start) && startPortion == DayPortion.SECOND_HALF) {
                first = false;
            } else if (d.equals(end) && endPortion == DayPortion.FIRST_HALF) {
                second = false;
            }
            DayKind kind = calendar.isHoliday(d) ? DayKind.HOLIDAY : calendar.isWeekend(d) ? DayKind.WEEKEND : DayKind.WORKING;
            BigDecimal amount = (first && second) ? ONE : HALF;
            if (kind != DayKind.WORKING && !countNonWorkingDays) {
                amount = BigDecimal.ZERO;
                excluded++;
                if (kind == DayKind.HOLIDAY) holidaysExcluded.add(d + " " + calendar.holidays().get(d));
            }
            days.add(new DayCharge(d, first, second, kind, calendar.holidays().get(d), amount));
            total = total.add(amount);
            byYear.merge(calendar.leaveYear().of(d), amount, BigDecimal::add);
        }
        byYear.values().removeIf(v -> v.signum() == 0);
        return new Calculation(total, byYear, days, days.size(), excluded, holidaysExcluded);
    }

    /** Charged days for hours of leave, rounded to 2 decimals (e.g. 2 hours of an 8-hour day = 0.25). */
    public static BigDecimal hoursToDays(BigDecimal hours, BigDecimal hoursPerDay) {
        return hours.divide(hoursPerDay, 2, java.math.RoundingMode.HALF_UP);
    }

    /**
     * Hourly (short) leave on one date: charges {@code days} if it is a working day. For overlap checks the
     * whole day counts as occupied, so an employee takes at most one hourly or half-day leave per date.
     */
    public static Calculation hourly(LocalDate date, BigDecimal days, WorkingCalendar calendar, boolean countNonWorkingDays) {
        DayKind kind = calendar.isHoliday(date) ? DayKind.HOLIDAY : calendar.isWeekend(date) ? DayKind.WEEKEND : DayKind.WORKING;
        boolean charged = kind == DayKind.WORKING || countNonWorkingDays;
        BigDecimal amount = charged ? days : BigDecimal.ZERO;
        Map<Integer, BigDecimal> byYear = new TreeMap<>();
        if (amount.signum() > 0) byYear.put(calendar.leaveYear().of(date), amount);
        List<String> holidaysExcluded = !charged && kind == DayKind.HOLIDAY ? List.of(date + " " + calendar.holidays().get(date)) : List.of();
        return new Calculation(amount, byYear, List.of(new DayCharge(date, true, true, kind, calendar.holidays().get(date), amount)),
                1, charged ? 0 : 1, holidaysExcluded);
    }

    /** A consecutive block of working days inside a combined absence. */
    public record Segment(LocalDate start, LocalDate end, int workingDays) {}

    /** Working days (not weekends, not holidays) from start to end inclusive. */
    public static List<LocalDate> workingDays(LocalDate start, LocalDate end, WorkingCalendar calendar) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) if (calendar.isWorkingDay(d)) out.add(d);
        return out;
    }

    /**
     * Splits the working days of [start, end] into consecutive blocks of the given sizes, in order. Each
     * block starts and ends on a working day, so weekends and holidays between blocks are never charged.
     */
    public static List<Segment> splitWorkingDays(LocalDate start, LocalDate end, WorkingCalendar calendar, List<Integer> sizes) {
        List<LocalDate> days = workingDays(start, end, calendar);
        int total = sizes.stream().mapToInt(Integer::intValue).sum();
        if (sizes.stream().anyMatch(n -> n < 1)) throw new IllegalArgumentException("Every part needs at least one day");
        if (total != days.size()) {
            throw new IllegalArgumentException("The dates cover " + days.size() + " working day(s) but the parts add up to " + total);
        }
        List<Segment> out = new ArrayList<>();
        int i = 0;
        for (int n : sizes) {
            out.add(new Segment(days.get(i), days.get(i + n - 1), n));
            i += n;
        }
        return out;
    }

    /** True when two occupation maps share any half-day. */
    public static boolean overlaps(List<DayCharge> a, List<DayCharge> b) {
        Map<LocalDate, DayCharge> index = new HashMap<>();
        for (DayCharge d : b) index.put(d.date(), d);
        for (DayCharge d : a) {
            DayCharge o = index.get(d.date());
            if (o != null && ((d.firstHalf() && o.firstHalf()) || (d.secondHalf() && o.secondHalf()))) return true;
        }
        return false;
    }

    /** Occupation map ignoring the calendar (every date occupied per portions). */
    public static List<DayCharge> occupation(LocalDate start, LocalDate end, DayPortion sp, DayPortion ep) {
        return calculate(start, end, sp, ep, new WorkingCalendar(java.time.ZoneOffset.UTC,
                EnumSet.allOf(java.time.DayOfWeek.class), Map.of()), true).days();
    }
}
