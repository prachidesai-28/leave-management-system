package com.hrp.platform.common;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.function.Supplier;

/**
 * System clock that one thread can move to another moment for a block of work.
 * Used only by the demo seeder, so that past leave history goes through the real validation, approval
 * and ledger code as if it had happened on those days. Other threads always see the real time.
 */
public final class ShiftableClock extends Clock {

    private static final ThreadLocal<Duration> SHIFT = new ThreadLocal<>();

    private final Clock base;

    public ShiftableClock(Clock base) {
        this.base = base;
    }

    /** Runs the work on this thread as if the current time were {@code at}. */
    public static <T> T runAt(Instant at, Supplier<T> work) {
        Duration previous = SHIFT.get();
        SHIFT.set(Duration.between(Instant.now(), at));
        try {
            return work.get();
        } finally {
            if (previous == null) SHIFT.remove();
            else SHIFT.set(previous);
        }
    }

    @Override
    public ZoneId getZone() {
        return base.getZone();
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return new ShiftableClock(base.withZone(zone));
    }

    @Override
    public Instant instant() {
        Duration shift = SHIFT.get();
        Instant now = base.instant();
        return shift == null ? now : now.plus(shift);
    }
}
