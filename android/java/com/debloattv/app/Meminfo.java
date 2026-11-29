package com.debloattv.app;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads memory figures without Android imports, so the parsing can be checked on a desktop JVM
 * against real {@code dumpsys meminfo} text.
 */
public final class Meminfo {

    public static final class RamUser {
        public final String process;
        public final long pssKb;

        public RamUser(String process, long pssKb) {
            this.process = process;
            this.pssKb = pssKb;
        }

        /** "com.foo:service" -> "com.foo"; anything that is not package-shaped is kept as is. */
        public String basePackage() {
            int colon = process.indexOf(':');
            return colon > 0 ? process.substring(0, colon) : process;
        }
    }

    private Meminfo() {
    }

    /**
     * Reads the "Total PSS by process" ranking out of {@code dumpsys meminfo}, falling back to the
     * per-pid headers when a firmware prints only those. Sorted largest first, one row per process
     * name, at most {@code limit} rows.
     */
    public static List<RamUser> parse(String text, int limit) {
        List<RamUser> found = new ArrayList<RamUser>();
        if (text == null) {
            return found;
        }
        String[] lines = text.split("\n");

        int start = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].trim().equals("Total PSS by process:")) {
                start = i + 1;
                break;
            }
        }
        if (start > 0) {
            for (int i = start; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.length() == 0) {
                    if (found.isEmpty()) {
                        continue;
                    }
                    break;
                }
                int colon = line.indexOf(':');
                if (colon <= 0 || line.charAt(colon - 1) != 'K') {
                    break;
                }
                try {
                    // colon sits after the K of "182,345K:", so the number ends at colon - 1.
                    long kb = Long.parseLong(
                            line.substring(0, colon - 1).replace(",", "").trim());
                    String rest = line.substring(colon + 1).trim();
                    int pidMark = rest.lastIndexOf(" (pid ");
                    String process = pidMark > 0 ? rest.substring(0, pidMark) : rest;
                    found.add(new RamUser(process.trim(), kb));
                } catch (NumberFormatException stop) {
                    break;
                }
            }
        }

        if (found.isEmpty()) {
            // Fallback: "** MEMINFO in pid 1234 [com.foo] **" followed by a TOTAL row.
            String current = null;
            boolean haveTotal = false;
            for (String raw : lines) {
                String line = raw.trim();
                if (line.startsWith("** MEMINFO in pid")) {
                    current = null;
                    haveTotal = false;
                    int open = line.indexOf('[');
                    int close = line.indexOf(']');
                    if (open > 0 && close > open) {
                        current = line.substring(open + 1, close).trim();
                    }
                } else if (current != null && !haveTotal && line.startsWith("TOTAL")) {
                    String[] tokens = line.split("\\s+");
                    for (int i = 1; i < tokens.length; i++) {
                        try {
                            found.add(new RamUser(current, Long.parseLong(tokens[i])));
                            haveTotal = true;
                            break;
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
            }
        }

        Collections.sort(found, new Comparator<RamUser>() {
            @Override
            public int compare(RamUser left, RamUser right) {
                if (left.pssKb == right.pssKb) {
                    return left.process.compareTo(right.process);
                }
                return left.pssKb > right.pssKb ? -1 : 1;
            }
        });

        List<RamUser> unique = new ArrayList<RamUser>();
        Set<String> seen = new LinkedHashSet<String>();
        for (RamUser user : found) {
            if (seen.add(user.process)) {
                unique.add(user);
                if (unique.size() >= limit) {
                    break;
                }
            }
        }
        return unique;
    }

    /** One /proc/meminfo value in kB, or -1 when the file does not have it. */
    public static long read(String key) {
        java.io.BufferedReader reader = null;
        try {
            reader = new java.io.BufferedReader(new java.io.FileReader("/proc/meminfo"));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith(key)) {
                    continue;
                }
                String[] tokens = line.split("\\s+");
                for (int i = 1; i < tokens.length; i++) {
                    try {
                        return Long.parseLong(tokens[i]);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        } catch (Throwable problem) {
            // No Android logging here: this class must stay loadable on a desktop JVM.
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return -1;
    }
}
