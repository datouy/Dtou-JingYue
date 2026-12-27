package com.dtou.nonroot;

import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Domain suffix matcher. A listed domain blocks itself and all of its subdomains. */
public final class DomainFilter {

    private final Set<String> blocked;

    private DomainFilter(Set<String> blocked) {
        this.blocked = Collections.unmodifiableSet(blocked);
    }

    public static DomainFilter fromLines(Iterable<String> lines) {
        Set<String> out = new HashSet<>();
        for (String raw : lines) {
            if (raw == null) continue;
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.startsWith("||")) line = line.substring(2);
            if (line.endsWith("^")) line = line.substring(0, line.length() - 1);
            line = line.toLowerCase(Locale.ROOT);
            while (line.endsWith(".")) line = line.substring(0, line.length() - 1);
            if (!line.isEmpty() && line.contains(".")) out.add(line);
        }
        return new DomainFilter(out);
    }

    public int size() {
        return blocked.size();
    }

    public boolean isBlocked(String host) {
        if (host == null) return false;
        String name = host.trim().toLowerCase(Locale.ROOT);
        while (name.endsWith(".")) name = name.substring(0, name.length() - 1);
        while (true) {
            if (blocked.contains(name)) return true;
            int dot = name.indexOf('.');
            if (dot < 0 || dot == name.length() - 1) return false;
            name = name.substring(dot + 1);
        }
    }
}
