package com.hrp.hr.leave.service;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Test-only bridge to package-private helpers. */
public final class BalanceLedgerServiceAccess {
    private BalanceLedgerServiceAccess() {}

    public static int monthsEmployedFromJoin(LocalDate join) {
        return BalanceLedgerService.monthsEmployedFromJoin(join);
    }

    public static BigDecimal roundToHalf(BigDecimal v) {
        return BalanceLedgerService.roundToHalf(v);
    }
}
