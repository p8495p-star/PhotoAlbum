package ru.mailcloud.web;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RadioStationCatalogTest {
    @Test
    public void requestedNewYearHlsStationIsFirst() {
        List<RadioStationCatalog.Entry> stations = RadioStationCatalog.entries();

        assertEquals(26, stations.size());
        assertEquals("Новогоднее радио", stations.get(0).name);
        assertEquals(
                "https://hls-01-montecarlo.hostingradio.ru/newyear/playlist.m3u8",
                stations.get(0).url);
    }

    @Test
    public void preservesTheM3uOrderAfterTheFirstStation() {
        List<RadioStationCatalog.Entry> stations = RadioStationCatalog.entries();

        assertEquals("Санкт-Петербург (105.9 FM)", stations.get(1).name);
        assertEquals(
                "https://montecarloreg.hostingradio.ru/spb.montecarlo96.aacp",
                stations.get(1).url);
        assertEquals("Москва (102.1 FM)", stations.get(2).name);
        assertEquals(
                "https://hls-01-montecarlo.hostingradio.ru/montecarlo/playlist.m3u8",
                stations.get(2).url);
        assertEquals("Winter Cup", stations.get(25).name);
        assertEquals(
                "https://hls-01-montecarlo.hostingradio.ru/wintercup/playlist.m3u8",
                stations.get(25).url);
    }

    @Test
    public void allStationUrlsAreUniqueAndUseHttps() {
        Set<String> urls = new HashSet<>();
        for (RadioStationCatalog.Entry station : RadioStationCatalog.entries()) {
            assertFalse(station.name.trim().isEmpty());
            assertTrue(station.url.startsWith("https://"));
            assertTrue("duplicate URL: " + station.url, urls.add(station.url));
        }
        assertEquals(26, urls.size());
    }

    @Test
    public void newYearStreamAppearsOnlyOnce() {
        int matches = 0;
        for (RadioStationCatalog.Entry station : RadioStationCatalog.entries()) {
            if ("https://hls-01-montecarlo.hostingradio.ru/newyear/playlist.m3u8"
                    .equals(station.url)) {
                matches++;
            }
        }
        assertEquals(1, matches);
    }
}
