package com.hrp.platform.reporting;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Tabular report output with the period and filters that produced it. Figures are computed by
 * deterministic services; {@code notes} describe missing or incomplete data.
 */
public record ReportResult(
        String reportId,
        String title,
        Map<String, Object> period,
        Map<String, Object> filters,
        List<Column> columns,
        List<Map<String, Object>> rows,
        Map<String, Object> totals,
        Chart chart,
        List<String> notes,
        Instant generatedAt) {

    public record Column(String key, String label, String type) {
        public static Column text(String key, String label) { return new Column(key, label, "text"); }
        public static Column number(String key, String label) { return new Column(key, label, "number"); }
        public static Column date(String key, String label) { return new Column(key, label, "date"); }
    }

    /** @param type "bar", "line" or "stackedBar"; series are column keys */
    public record Chart(String type, String xKey, List<String> series) {}
}
