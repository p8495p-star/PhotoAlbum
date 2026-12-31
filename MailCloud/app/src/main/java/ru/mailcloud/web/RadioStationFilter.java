package ru.mailcloud.web;

import java.util.Locale;

/** Keeps only seasonal stations and the requested Monte Carlo / Chocolate brands. */
final class RadioStationFilter {
    private static final String[] SEASONAL_MARKERS = {
            "christmas", "xmas", "newyear", "new year", "new-year",
            "weihnacht", "weihnachten", "weihnachts", "noel", "navidad",
            "natale", "holiday", "radioholiday", "santa", "jingle", "carol",
            "рождеств", "новогод", "новый год", "новый-год"
    };

    private RadioStationFilter() {
    }

    static boolean isAllowed(String name, String url) {
        String station = normalize(name) + " " + normalize(url);
        if (containsAny(station, SEASONAL_MARKERS)) return true;

        if (station.contains("monte carlo")
                || station.contains("monte-carlo")
                || station.contains("montecarlo")
                || station.contains("radiomonaco")
                || station.contains("radiomontecarlo")
                || station.contains("rmcweb")
                || station.contains("mc-mcgold")
                || station.contains("mc-italiano")
                || station.contains("montecarlo.hostingradio")) {
            return true;
        }

        return station.contains("chocolate")
                || station.contains("chocolad")
                || station.contains("chocolat")
                || station.contains("шоколад")
                || station.contains("shokolad")
                || station.contains("chokolad")
                || station.contains("choco.hostingradio")
                || station.contains("elitecomunicacion.es");
    }

    static int groupOrder(String name, String url) {
        String station = normalize(name) + " " + normalize(url);
        if (containsAny(station, SEASONAL_MARKERS)) return 0;
        if (station.contains("monte")
                || station.contains("rmcweb")
                || station.contains("radiomonaco")) return 1;
        return 2;
    }

    private static boolean containsAny(String value, String[] markers) {
        for (String marker : markers) {
            if (value.contains(marker)) return true;
        }
        return false;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT).replace('_', ' ');
    }
}
