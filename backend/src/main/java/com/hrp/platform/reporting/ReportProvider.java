package com.hrp.platform.reporting;

import com.hrp.platform.security.CurrentUser;

import java.util.List;

/**
 * Extension point: a module registers predefined, permission-checked reports. Reports are the only
 * way the AI layer obtains aggregate figures; it can never run arbitrary queries.
 */
public interface ReportProvider {

    String id();

    String moduleId();

    String title();

    String description();

    /** The user needs at least one of these permissions to run the report. */
    List<String> anyPermission();

    /** Parameter names this report accepts (subset of {@link ReportParams} fields). */
    List<String> parameters();

    /** Implementations must scope data to what {@code user} may see. */
    ReportResult run(CurrentUser user, ReportParams params);
}
