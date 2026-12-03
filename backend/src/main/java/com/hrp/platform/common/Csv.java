package com.hrp.platform.common;

import java.util.*;

/**
 * Minimal RFC 4180 CSV reader for imports: quoted fields, doubled quotes, commas and
 * line breaks inside quotes, CRLF or LF line endings and a leading byte-order mark.
 */
public final class Csv {

    private Csv() {}

    /** A data row: its 1-based line number in the file (header is line 1) and values by normalized header name. */
    public record Row(int line, Map<String, String> values) {
        public String get(String column) {
            String v = values.get(column);
            return v == null || v.isBlank() ? null : v.trim();
        }
    }

    public record Table(List<String> headers, List<Row> rows) {}

    /** Parses text with a header row. Headers are lower-cased with spaces and dashes turned into underscores. */
    public static Table parse(String text, int maxRows) {
        if (text == null || text.isBlank()) throw ApiException.badRequest("EMPTY_FILE", "The file is empty");
        String s = text.startsWith("﻿") ? text.substring(1) : text;
        List<List<String>> records = new ArrayList<>();
        List<Integer> lines = new ArrayList<>();
        List<String> current = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int line = 1;
        int recordLine = 1;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < s.length() && s.charAt(i + 1) == '"') { field.append('"'); i++; }
                    else quoted = false;
                } else {
                    if (c == '\n') line++;
                    field.append(c);
                }
            } else if (c == '"' && field.isEmpty()) {
                quoted = true;
            } else if (c == ',') {
                current.add(field.toString());
                field.setLength(0);
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < s.length() && s.charAt(i + 1) == '\n') i++;
                current.add(field.toString());
                field.setLength(0);
                if (!(current.size() == 1 && current.get(0).isBlank())) { records.add(current); lines.add(recordLine); }
                current = new ArrayList<>();
                line++;
                recordLine = line;
            } else {
                field.append(c);
            }
        }
        if (quoted) throw ApiException.badRequest("INVALID_CSV", "A quoted value starting on line " + recordLine + " is never closed");
        current.add(field.toString());
        if (!(current.size() == 1 && current.get(0).isBlank())) { records.add(current); lines.add(recordLine); }
        if (records.isEmpty()) throw ApiException.badRequest("EMPTY_FILE", "The file is empty");

        List<String> headers = records.get(0).stream()
                .map(h -> h.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_')).toList();
        if (records.size() - 1 > maxRows) {
            throw ApiException.badRequest("TOO_MANY_ROWS", "A file can have at most " + maxRows + " rows; this one has " + (records.size() - 1));
        }
        List<Row> rows = new ArrayList<>();
        for (int r = 1; r < records.size(); r++) {
            List<String> rec = records.get(r);
            Map<String, String> values = new LinkedHashMap<>();
            for (int c = 0; c < headers.size(); c++) values.put(headers.get(c), c < rec.size() ? rec.get(c) : "");
            rows.add(new Row(lines.get(r), values));
        }
        return new Table(headers, rows);
    }

    /** Fails with a clear message when a required column is missing from the header row. */
    public static void requireColumns(Table t, String... columns) {
        List<String> missing = Arrays.stream(columns).filter(c -> !t.headers().contains(c)).toList();
        if (!missing.isEmpty()) {
            throw ApiException.badRequest("MISSING_COLUMNS", "The header row is missing: " + String.join(", ", missing));
        }
    }
}
