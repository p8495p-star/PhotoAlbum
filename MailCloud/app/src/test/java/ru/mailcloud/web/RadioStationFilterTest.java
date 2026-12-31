package ru.mailcloud.web;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RadioStationFilterTest {
    @Test
    public void keepsChristmasAndNewYearStations() {
        assertTrue(RadioStationFilter.isAllowed(
                "1000 Christmas Hits", "http://example.test/stream"));
        assertTrue(RadioStationFilter.isAllowed(
                "Antenne Weihnachts-Hits", "http://example.test/stream"));
        assertTrue(RadioStationFilter.isAllowed(
                "Новогоднее радио", "http://example.test/stream"));
        assertTrue(RadioStationFilter.isAllowed(
                "Рождественские гимны", "http://example.test/stream"));
        assertEquals(0, RadioStationFilter.groupOrder(
                "Christmas FM", "https://example.test/stream"));
    }

    @Test
    public void keepsMonteCarloStationsAndChannels() {
        assertTrue(RadioStationFilter.isAllowed(
                "RMC Great Artists", "http://edge.radiomontecarlo.net/rmcweb007"));
        assertTrue(RadioStationFilter.isAllowed(
                "Радио Monte Carlo", "https://montecarlo.hostingradio.ru/montecarlo96.aacp"));
        assertTrue(RadioStationFilter.isAllowed(
                "Radio Monaco 98.2", "http://radiomonaco.ice.infomaniak.ch/stream"));
        assertEquals(1, RadioStationFilter.groupOrder(
                "RMC Hits", "https://example.test/rmcweb001"));
    }

    @Test
    public void keepsChocolateStreams() {
        assertTrue(RadioStationFilter.isAllowed(
                "Радио Шоколад", "https://choco.hostingradio.ru:10010/fm"));
        assertTrue(RadioStationFilter.isAllowed(
                "Chocolate FM", "http://streaming5.elitecomunicacion.es:8082/live.mp3"));
        assertEquals(2, RadioStationFilter.groupOrder(
                "Радио Шоколад", "https://choco.hostingradio.ru:10010/fm"));
    }

    @Test
    public void removesUnrequestedStations() {
        assertFalse(RadioStationFilter.isAllowed(
                "Classic Vinyl HD", "https://icecast.walmradio.com:8443/classic"));
        assertFalse(RadioStationFilter.isAllowed(
                "Юмор FM", "http://live.humorfm.by:8000/stream"));
        assertFalse(RadioStationFilter.isAllowed(
                "1000 HITS 80s", "http://example.test/80s"));
    }
}
