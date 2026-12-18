package ru.mailcloud.web;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

final class RadioStation {
    final String name;
    final String url;

    private RadioStation(String name, String url) {
        this.name = name;
        this.url = url;
    }

    static List<RadioStation> load(Context context) {
        Map<String, String> knownNames = knownNames();
        ArrayList<RadioStation> stations = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        try {
            StringBuilder encoded = new StringBuilder(60000);
            String[] assets = {
                    "radio_urls_01.b64",
                    "radio_urls_02.b64",
                    "radio_urls_03.b64",
                    "radio_urls_04.b64",
                    "radio_urls_05.b64",
                    "radio_urls_06.b64"
            };
            for (String asset : assets) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                        context.getAssets().open(asset), StandardCharsets.US_ASCII))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        encoded.append(line.trim());
                    }
                }
            }

            byte[] compressed = Base64.decode(encoded.toString(), Base64.DEFAULT);
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(compressed));
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(gzip, StandardCharsets.UTF_8))) {
                String url;
                while ((url = reader.readLine()) != null) {
                    url = url.trim();
                    if (!isHttpUrl(url) || !seen.add(url)) continue;
                    String name = knownNames.get(url);
                    if (name == null || name.trim().isEmpty()) name = fallbackName(url);
                    stations.add(new RadioStation(name, url));
                }
            }
        } catch (Exception exception) {
            // Keep the curated part usable if a damaged or incomplete asset is encountered.
            stations.clear();
            seen.clear();
            for (Map.Entry<String, String> entry : knownNames.entrySet()) {
                stations.add(new RadioStation(entry.getValue(), entry.getKey()));
            }
        }

        return Collections.unmodifiableList(stations);
    }

    private static boolean isHttpUrl(String value) {
        return value != null && (value.startsWith("http://") || value.startsWith("https://"));
    }

    private static String fallbackName(String url) {
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        if (host == null || host.trim().isEmpty()) return "Интернет-радио";
        host = host.toLowerCase(java.util.Locale.US);
        if (host.startsWith("www.")) host = host.substring(4);
        return host;
    }

    private static Map<String, String> knownNames() {
        Map<String, String> names = new HashMap<>();
        add(names, "Classic Vinyl HD", "https://icecast.walmradio.com:8443/classic");
        add(names, ".977 Hitz", "http://playerservices.streamtheworld.com/pls/977_HITS.pls");
        add(names, "Classic Vinyl HD Opus", "https://icecast.walmradio.com:8443/classic_opus");
        add(names, ".977 The Mix", "http://playerservices.streamtheworld.com/pls/977_MIX.pls");
        add(names, "Hits 1 Algérie", "https://radio12.pro-fhi.net/listen/whmnrlow/stream");
        add(names, "Юмор FM", "http://live.humorfm.by:8000/veseloeradio");
        add(names, "LOS 40 Principales España", "https://playerservices.streamtheworld.com/api/livestream-redirect/Los40.mp3");
        add(names, "Radio 105 Network", "http://icecast.unitedradio.it/Radio105.mp3");
        add(names, "1LIVE", "http://wdr-1live-live.icecast.wdr.de/wdr/1live/live/mp3/128/stream.mp3");
        add(names, "Chocolate FM", "http://streaming5.elitecomunicacion.es:8082/live.mp3");
        add(names, "1000 HITS 80s", "http://c2.auracast.net:8048/stream");
        add(names, "Antenne Bayern", "http://mp3channels.webradio.antenne.de/antenne");
        add(names, "Gold", "https://media-ssl.musicradio.com/GoldMP3");
        add(names, "1.FM - Absolute Country Hits Radio", "http://strm112.1.fm/acountry_mobile_mp3");
        add(names, "Miami Beach Radio", "https://streaming.radiostreamlive.com/miamibeachradio_devices");
        add(names, "Los 40 Principales México", "http://provisioning.streamtheworld.com/pls/LOS40_MEXICO.pls");
        add(names, "Play 90's", "http://live.playradio.org:9090/90HD");
        add(names, "Clouds FM", "http://eu6.fastcast4u.com:5306/;");
        add(names, "Chocolate FM Mobile", "http://streaming5.elitecomunicacion.es:8082/live32.aac");
        add(names, "Rádio Saudade FM 99.7", "https://playerservices.streamtheworld.com/api/livestream-redirect/SAUDADE_FMAAC.aac");
        add(names, "Oldies Internet Radio", "http://162.244.81.98:8140/listen");
        add(names, "Oxygen The 80s Hits", "https://oxygenmusic.hu:8443/oxygenthe80shits");
        add(names, "Radio 5 Turkey", "https://radyo.yayin.com.tr/tunein/radiotrc.asx");
        add(names, "Sláger FM", "http://92.61.114.159:7812/slagerfm256.mp3");
        add(names, "Radio Dalmacija", "http://shoutcast.pondi.hr:8000/listen.pls");
        add(names, "Radio Zu", "http://zuicast.digitalag.ro:9420/zu");
        add(names, "Oriat FM", "http://194.5.152.248:8000/fm");
        add(names, "Nostalgie New York", "http://c32.radioboss.fm:8139/stream");
        add(names, "Top Latino", "http://online.radiodifusion.net:8020/stream");
        add(names, "MegaStarFM", "http://megastar.cope.stream.flumotion.com/cope/megastar.mp3.m3u");
        add(names, "Sfera 102.2", "http://sfera.live24.gr/sfera4132");
        add(names, "Radio 10", "http://playerservices.streamtheworld.com/api/livestream-redirect/RADIO10.mp3");
        add(names, "Radio Tabassum", "http://tabassum.uz:9000/alo_low");
        add(names, "1980s.FM", "http://hi5.1980s.fm/;stream.mp3");
        add(names, "Exa FM 104.9", "http://playerservices.streamtheworld.com/pls/XHEXA.pls");
        add(names, "Mega Hits", "http://provisioning.streamtheworld.com/pls/mega_hits.pls");
        add(names, "Radio 1 — классические хиты", "http://stream.radioreklama.bg/radio164");
        add(names, "Hit Radio FFH", "http://mp3.ffh.de/radioffh/hqlivestream.mp3");
        add(names, "Virgin Radio Romania", "http://virginradio.ro/VirginRadioRomania-live.m3u");
        add(names, "1.FM - Alternative Rock X Hits Radio", "http://strm112.1.fm/x_mobile_mp3");
        add(names, "CLASSIC HITS RADIO Italia", "https://classichitsradio.streamingmedia.it/play");
        add(names, "Libyana Hits FM", "http://proxima.shoutca.st:8946/stream");
        add(names, "TRANCE by rautemusik", "https://trance-high.rautemusik.fm/?ref=radiobrowser");
        add(names, "100hitz - Top 40", "http://pureplay.cdnstream1.com/6025_128.mp3?DIST=TuneIn&TGT=TuneIn&maxServers=2&gdpr=0&us_privacy=1YNY");
        add(names, "Radio Arabella München", "http://rs26.stream24.net/stream?ref=radioarabella.de");
        add(names, "Radio Kiss Kiss Hits", "http://ice08.fluidstream.net/kk_hits.aac");
        add(names, "Radio Monaco 98.2", "http://radiomonaco.ice.infomaniak.ch/radiomonaco-128.mp3");
        add(names, "Instrumental Hits Radio", "http://162.244.81.98:8130/listen");
        add(names, "Legendy FM", "http://live.legendy.by:8000/legendyfm");
        add(names, "98.8 Kiss FM", "http://stream.kissfm.de/kissfm/mp3-128/internetradio/");
        return names;
    }

    private static void add(Map<String, String> names, String name, String url) {
        names.put(url, name);
    }
}
