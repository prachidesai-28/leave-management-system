package com.hrp.platform.reporting;

import com.hrp.platform.common.ApiException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Validated report parameters. All values are typed; no free-form query text is ever accepted. */
public record ReportParams(LocalDate from, LocalDate to, UUID departmentId, UUID leaveTypeId, String status, Integer year,
                           String scope) {

    public static final int MAX_RANGE_DAYS = 400;

    public ReportParams validated(LocalDate defaultFrom, LocalDate defaultTo) {
        LocalDate f = from != null ? from : defaultFrom;
        LocalDate t = to != null ? to : defaultTo;
        if (f != null && t != null) {
            if (t.isBefore(f)) throw ApiException.badRequest("INVALID_REPORT_RANGE", "The end date is before the start date");
            if (ChronoUnit.DAYS.between(f, t) > MAX_RANGE_DAYS) throw ApiException.badRequest("INVALID_REPORT_RANGE", "Report ranges are limited to " + MAX_RANGE_DAYS + " days");
        }
        if (year != null && (year < 2000 || year > 2100)) throw ApiException.badRequest("INVALID_REPORT_YEAR", "Year is out of range");
        if (status != null && !status.matches("DRAFT|PENDING|APPROVED|REJECTED|CANCELLED")) {
            throw ApiException.badRequest("INVALID_REPORT_STATUS", "Unknown status filter");
        }
        if (scope != null && !scope.matches("SELF|TEAM|ORG")) throw ApiException.badRequest("INVALID_REPORT_SCOPE", "Unknown scope");
        return new ReportParams(f, t, departmentId, leaveTypeId, status, year, scope);
    }
}
