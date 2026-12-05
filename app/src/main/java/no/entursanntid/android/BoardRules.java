package no.entursanntid.android;

import java.time.*;
import java.util.*;
import java.util.function.Function;

final class BoardRules {
    static final ZoneId OSLO = ZoneId.of("Europe/Oslo");

    static <T> List<T> window(List<T> ordered, Function<T, Instant> time, Instant now, int minutes) {
        if (ordered.isEmpty()) return List.of();
        Instant first = time.apply(ordered.get(0));
        Instant cutoff = now.plusSeconds(minutes * 60L);
        return ordered.stream().filter(row -> {
            Instant arrival = time.apply(row);
            return !arrival.isAfter(cutoff) || arrival.isBefore(first.plusSeconds(100));
        }).collect(java.util.stream.Collectors.toList());
    }

    static boolean afternoon(LocalTime now, LocalTime change) {
        return !now.isBefore(change);
    }

    static long refreshSeconds(long until, boolean live) {
        if (until > 3600) return Math.min(900, until - 3600);
        if (until > 1200) return Math.min(300, until - 1200);
        if (until > 300) return Math.min(60, until - 300);
        return live ? 30 : 60;
    }

    private BoardRules() {}
}
