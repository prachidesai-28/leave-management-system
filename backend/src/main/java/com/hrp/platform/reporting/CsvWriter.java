package com.hrp.platform.reporting;

import java.util.Map;

/** RFC 4180 CSV with spreadsheet formula-injection protection. */
public final class CsvWriter {
    private CsvWriter() {}

    public static String write(ReportResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append('﻿'); // BOM so spreadsheet tools detect UTF-8
        sb.append(cell("Report")).append(',').append(cell(r.title())).append("\r\n");
        for (Map.Entry<String, Object> e : r.period().entrySet()) sb.append(cell(e.getKey())).append(',').append(cell(e.getValue())).append("\r\n");
        for (Map.Entry<String, Object> e : r.filters().entrySet()) sb.append(cell("filter:" + e.getKey())).append(',').append(cell(e.getValue())).append("\r\n");
        sb.append("\r\n");
        for (int i = 0; i < r.columns().size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(cell(r.columns().get(i).label()));
        }
        sb.append("\r\n");
        for (Map<String, Object> row : r.rows()) {
            for (int i = 0; i < r.columns().size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(cell(row.get(r.columns().get(i).key())));
            }
            sb.append("\r\n");
        }
        return sb.toString();
    }

    static String cell(Object value) {
        if (value == null) return "";
        String s = value.toString();
        if (!s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0 && !(value instanceof Number)) s = "'" + s;
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) s = "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }
}
