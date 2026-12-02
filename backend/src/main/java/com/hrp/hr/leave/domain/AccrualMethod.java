package com.hrp.hr.leave.domain;

public enum AccrualMethod {
    /** Full annual allocation credited at the start of the leave year (prorated for joiners if configured). */
    UPFRONT,
    /** annualAllocation / 12 credited at the start of each employed month. */
    MONTHLY
}
