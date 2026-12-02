package com.hrp.platform.modules;

/** Minimal semantic-version parsing and range matching (comparators: >=, >, <=, <, =). */
public record SemVer(int major, int minor, int patch) implements Comparable<SemVer> {

    public static SemVer parse(String value) {
        String core = value.trim();
        int dash = core.indexOf('-');
        if (dash >= 0) core = core.substring(0, dash);
        String[] parts = core.split("\\.");
        if (parts.length != 3) throw new IllegalArgumentException("Invalid semantic version: " + value);
        try {
            return new SemVer(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid semantic version: " + value);
        }
    }

    /** Returns true if this version satisfies every comparator in the space-separated range. */
    public boolean satisfies(String range) {
        if (range == null || range.isBlank() || range.trim().equals("*")) return true;
        for (String token : range.trim().split("\\s+")) {
            String op;
            String ver;
            if (token.startsWith(">=") || token.startsWith("<=")) { op = token.substring(0, 2); ver = token.substring(2); }
            else if (token.startsWith(">") || token.startsWith("<") || token.startsWith("=")) { op = token.substring(0, 1); ver = token.substring(1); }
            else { op = "="; ver = token; }
            int cmp = compareTo(parse(ver));
            boolean ok = switch (op) {
                case ">=" -> cmp >= 0;
                case "<=" -> cmp <= 0;
                case ">" -> cmp > 0;
                case "<" -> cmp < 0;
                default -> cmp == 0;
            };
            if (!ok) return false;
        }
        return true;
    }

    @Override
    public int compareTo(SemVer o) {
        if (major != o.major) return Integer.compare(major, o.major);
        if (minor != o.minor) return Integer.compare(minor, o.minor);
        return Integer.compare(patch, o.patch);
    }

    @Override
    public String toString() {
        return major + "." + minor + "." + patch;
    }
}
