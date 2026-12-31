package ru.mailcloud.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Curated Monte Carlo station catalog, kept in the user's preferred order. */
final class RadioStationCatalog {
    static final class Entry {
        final String name;
        final String url;

        private Entry(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    private static final List<Entry> ENTRIES;

    static {
        ArrayList<Entry> stations = new ArrayList<>();

        // The requested New Year HLS stream is deliberately the first station.
        add(stations, "Новогоднее радио",
                "https://hls-01-montecarlo.hostingradio.ru/newyear/playlist.m3u8");
        add(stations, "Санкт-Петербург (105.9 FM)",
                "https://montecarloreg.hostingradio.ru/spb.montecarlo96.aacp");
        add(stations, "Москва (102.1 FM)",
                "https://hls-01-montecarlo.hostingradio.ru/montecarlo/playlist.m3u8");
        add(stations, "Bossa Nova",
                "https://hls-01-montecarlo.hostingradio.ru/mcbossa/playlist.m3u8");
        add(stations, "Chill Lounge",
                "https://hls-01-montecarlo.hostingradio.ru/chilllonge/playlist.m3u8");
        add(stations, "Meditation",
                "https://hls-01-montecarlo.hostingradio.ru/meditation/playlist.m3u8");
        add(stations, "Nights",
                "https://hls-01-montecarlo.hostingradio.ru/mcnight/playlist.m3u8");
        add(stations, "Sweet",
                "https://hls-01-montecarlo.hostingradio.ru/mcsweet/playlist.m3u8");
        add(stations, "Wonderful Blues",
                "https://hls-01-montecarlo.hostingradio.ru/blues/playlist.m3u8");
        add(stations, "Время джаза",
                "https://hls-01-montecarlo.hostingradio.ru/mcjazz/playlist.m3u8");
        add(stations, "Музыка без слов",
                "https://hls-01-montecarlo.hostingradio.ru/muzykabezslov/playlist.m3u8");
        add(stations, "Covers",
                "https://hls-01-montecarlo.hostingradio.ru/mccovers/playlist.m3u8");
        add(stations, "Funk Cocktail",
                "https://hls-01-montecarlo.hostingradio.ru/funkcoctail/playlist.m3u8");
        add(stations, "Golf Cup",
                "https://hls-01-montecarlo.hostingradio.ru/golfcup/playlist.m3u8");
        add(stations, "Megapolis",
                "https://hls-01-montecarlo.hostingradio.ru/megapolis/playlist.m3u8");
        add(stations, "Megapolis by Tenet",
                "https://hls-01-montecarlo.hostingradio.ru/megapolis-tenet/playlist.m3u8");
        add(stations, "Notestyle",
                "https://hls-01-montecarlo.hostingradio.ru/notestyle/playlist.m3u8");
        add(stations, "Pioneer × Monte Carlo",
                "https://hls-01-montecarlo.hostingradio.ru/stile/playlist.m3u8");
        add(stations, "Best of Crossover",
                "https://hls-01-montecarlo.hostingradio.ru/crossover/playlist.m3u8");
        add(stations, "Золотая коллекция",
                "https://hls-01-montecarlo.hostingradio.ru/mcgold/playlist.m3u8");
        add(stations, "Мировое кино",
                "https://hls-01-montecarlo.hostingradio.ru/mirkino/playlist.m3u8");
        add(stations, "Песни о любви",
                "https://hls-01-montecarlo.hostingradio.ru/pesniolyubvi/playlist.m3u8");
        add(stations, "France",
                "https://hls-01-montecarlo.hostingradio.ru/france/playlist.m3u8");
        add(stations, "Monte Italiano",
                "https://hls-01-montecarlo.hostingradio.ru/italiano/playlist.m3u8");
        add(stations, "Summertime",
                "https://hls-01-montecarlo.hostingradio.ru/summertime/playlist.m3u8");
        add(stations, "Winter Cup",
                "https://hls-01-montecarlo.hostingradio.ru/wintercup/playlist.m3u8");

        ENTRIES = Collections.unmodifiableList(stations);
    }

    private RadioStationCatalog() {
    }

    static List<Entry> entries() {
        return ENTRIES;
    }

    private static void add(List<Entry> stations, String name, String url) {
        stations.add(new Entry(name, url));
    }
}
