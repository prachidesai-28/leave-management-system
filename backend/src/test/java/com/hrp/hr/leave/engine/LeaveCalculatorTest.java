package com.hrp.hr.leave.engine;

import com.hrp.hr.leave.domain.DayPortion;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Map;

import static com.hrp.hr.leave.domain.DayPortion.*;
import static org.assertj.core.api.Assertions.*;

class LeaveCalculatorTest {

    private static final WorkingCalendar CAL = new WorkingCalendar(ZoneId.of("Asia/Kolkata"),
            EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
            Map.of(LocalDate.of(2026, 11, 9), "Diwali", LocalDate.of(2026, 12, 25), "Christmas", LocalDate.of(2027, 1, 1), "New Year"));

    private static BigDecimal days(String start, String end, DayPortion sp, DayPortion ep) {
        return LeaveCalculator.calculate(LocalDate.parse(start), LocalDate.parse(end), sp, ep, CAL, false).chargeableDays();
    }

    @Test
    void combinedLeaveSplitsWorkingDaysIntoConsecutiveBlocks() {
        // Thu 5 Nov - Thu 12 Nov 2026: Diwali (Mon 9) and the weekend are skipped -> 5 working days.
        var parts = LeaveCalculator.splitWorkingDays(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-12"), CAL, java.util.List.of(2, 1, 2));
        assertThat(parts).extracting(LeaveCalculator.Segment::start).containsExactly(
                LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-11"));
        assertThat(parts).extracting(LeaveCalculator.Segment::end).containsExactly(
                LocalDate.parse("2026-11-06"), LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-12"));
        assertThatThrownBy(() -> LeaveCalculator.splitWorkingDays(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-12"), CAL, java.util.List.of(2, 2)))
                .hasMessageContaining("5 working day(s)").hasMessageContaining("add up to 4");
        assertThatThrownBy(() -> LeaveCalculator.splitWorkingDays(LocalDate.parse("2026-11-05"), LocalDate.parse("2026-11-12"), CAL, java.util.List.of(5, 0)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fullWeekExcludesWeekend() {
        assertThat(days("2026-10-19", "2026-10-25", FULL, FULL)).isEqualByComparingTo("5");
    }

    @Test
    void holidaysAreNotCharged() {
        LeaveCalculator.Calculation c = LeaveCalculator.calculate(LocalDate.parse("2026-11-09"), LocalDate.parse("2026-11-13"), FULL, FULL, CAL, false);
        assertThat(c.chargeableDays()).isEqualByComparingTo("4");
        assertThat(c.holidaysExcluded()).singleElement().asString().contains("Diwali");
        assertThat(c.nonWorkingDaysExcluded()).isEqualTo(1);
    }

    @Test
    void countNonWorkingDaysPolicyChargesEverything() {
        BigDecimal d = LeaveCalculator.calculate(LocalDate.parse("2026-10-23"), LocalDate.parse("2026-10-26"), FULL, FULL, CAL, true).chargeableDays();
        assertThat(d).isEqualByComparingTo("4");
    }

    @Test
    void halfDays() {
        assertThat(days("2026-10-20", "2026-10-20", FIRST_HALF, FIRST_HALF)).isEqualByComparingTo("0.5");
        assertThat(days("2026-10-20", "2026-10-20", SECOND_HALF, SECOND_HALF)).isEqualByComparingTo("0.5");
        assertThat(days("2026-10-20", "2026-10-22", SECOND_HALF, FIRST_HALF)).isEqualByComparingTo("2");
        assertThat(days("2026-10-20", "2026-10-22", SECOND_HALF, FULL)).isEqualByComparingTo("2.5");
    }

    @Test
    void halfDayOnWeekendCostsNothing() {
        assertThat(days("2026-10-24", "2026-10-24", FIRST_HALF, FIRST_HALF)).isEqualByComparingTo("0");
    }

    @Test
    void invalidPortionsAreRejected() {
        assertThat(LeaveCalculator.validatePortions(LocalDate.parse("2026-10-20"), LocalDate.parse("2026-10-22"), FIRST_HALF, FULL)).isPresent();
        assertThat(LeaveCalculator.validatePortions(LocalDate.parse("2026-10-20"), LocalDate.parse("2026-10-22"), FULL, SECOND_HALF)).isPresent();
        assertThat(LeaveCalculator.validatePortions(LocalDate.parse("2026-10-20"), LocalDate.parse("2026-10-20"), FIRST_HALF, FULL)).isPresent();
        assertThat(LeaveCalculator.validatePortions(LocalDate.parse("2026-10-22"), LocalDate.parse("2026-10-20"), FULL, FULL)).isPresent();
        assertThatThrownBy(() -> days("2026-10-22", "2026-10-20", FULL, FULL)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void spanLimit() {
        assertThat(LeaveCalculator.validatePortions(LocalDate.parse("2026-01-01"), LocalDate.parse("2027-01-02"), FULL, FULL)).isPresent();
    }

    @Test
    void yearBoundarySplitsChargePerYear() {
        LeaveCalculator.Calculation c = LeaveCalculator.calculate(LocalDate.parse("2026-12-28"), LocalDate.parse("2027-01-05"), FULL, FULL, CAL, false);
        // Dec 28-31 = 4 working days; Jan 1 holiday, Jan 2-3 weekend, Jan 4-5 = 2
        assertThat(c.byYear()).containsEntry(2026, new BigDecimal("4.0")).containsEntry(2027, new BigDecimal("2.0"));
        assertThat(c.chargeableDays()).isEqualByComparingTo("6");
    }

    @Test
    void leapDayIsAnOrdinaryDay() {
        WorkingCalendar cal = new WorkingCalendar(ZoneId.of("UTC"), EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), Map.of());
        // 2028-02-28 (Mon) .. 2028-03-01 (Wed) includes Feb 29 (Tue)
        assertThat(LeaveCalculator.calculate(LocalDate.parse("2028-02-28"), LocalDate.parse("2028-03-01"), FULL, FULL, cal, false).chargeableDays())
                .isEqualByComparingTo("3");
    }

    @Test
    void customWorkingWeek() {
        WorkingCalendar sixDay = new WorkingCalendar(ZoneId.of("UTC"), EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.SATURDAY), Map.of());
        assertThat(LeaveCalculator.calculate(LocalDate.parse("2026-10-19"), LocalDate.parse("2026-10-25"), FULL, FULL, sixDay, false).chargeableDays())
                .isEqualByComparingTo("6");
    }

    @Test
    void overlapIsHalfDayAware() {
        var morning = LeaveCalculator.occupation(LocalDate.parse("2026-10-20"), LocalDate.parse("2026-10-20"), FIRST_HALF, FIRST_HALF);
        var afternoon = LeaveCalculator.occupation(LocalDate.parse("2026-10-20"), LocalDate.parse("2026-10-20"), SECOND_HALF, SECOND_HALF);
        var fullDay = LeaveCalculator.occupation(LocalDate.parse("2026-10-20"), LocalDate.parse("2026-10-21"), FULL, FULL);
        assertThat(LeaveCalculator.overlaps(morning, afternoon)).isFalse();
        assertThat(LeaveCalculator.overlaps(morning, fullDay)).isTrue();
        var startsAfternoon = LeaveCalculator.occupation(LocalDate.parse("2026-10-21"), LocalDate.parse("2026-10-22"), SECOND_HALF, FULL);
        var endsMorning = LeaveCalculator.occupation(LocalDate.parse("2026-10-19"), LocalDate.parse("2026-10-21"), FULL, FIRST_HALF);
        assertThat(LeaveCalculator.overlaps(startsAfternoon, endsMorning)).isFalse();
    }
}
