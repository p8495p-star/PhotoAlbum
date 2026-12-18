package ru.mailcloud.web;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

final class RadioStation {
    final String name;
    final String url;

    private RadioStation(String name, String url) {
        this.name = name;
        this.url = url;
    }

    static List<RadioStation> load(Context context) {
        String[][] rows = {
            {"Classic Vinyl HD", "https://icecast.walmradio.com:8443/classic"},
            {".977 Hitz", "http://playerservices.streamtheworld.com/pls/977_HITS.pls"},
            {"Classic Vinyl HD Opus", "https://icecast.walmradio.com:8443/classic_opus"},
            {".977 The Mix", "http://playerservices.streamtheworld.com/pls/977_MIX.pls"},
            {"Hits 1 Algérie", "https://radio12.pro-fhi.net/listen/whmnrlow/stream"},
            {"Юмор FM", "http://live.humorfm.by:8000/veseloeradio"},
            {"LOS 40 Principales España", "https://playerservices.streamtheworld.com/api/livestream-redirect/Los40.mp3"},
            {"Radio 105 Network", "http://icecast.unitedradio.it/Radio105.mp3"},
            {"1LIVE", "http://wdr-1live-live.icecast.wdr.de/wdr/1live/live/mp3/128/stream.mp3"},
            {"Chocolate FM", "http://streaming5.elitecomunicacion.es:8082/live.mp3"},
            {"1000 HITS 80s", "http://c2.auracast.net:8048/stream"},
            {"Antenne Bayern", "http://mp3channels.webradio.antenne.de/antenne"},
            {"Gold", "https://media-ssl.musicradio.com/GoldMP3"},
            {"1.FM - Absolute Country Hits Radio", "http://strm112.1.fm/acountry_mobile_mp3"},
            {"Miami Beach Radio", "https://streaming.radiostreamlive.com/miamibeachradio_devices"},
            {"Los 40 Principales México", "http://provisioning.streamtheworld.com/pls/LOS40_MEXICO.pls"},
            {"Play 90's", "http://live.playradio.org:9090/90HD"},
            {"Clouds FM", "http://eu6.fastcast4u.com:5306/;"},
            {"Chocolate FM Mobile", "http://streaming5.elitecomunicacion.es:8082/live32.aac"},
            {"Rádio Saudade FM 99.7", "https://playerservices.streamtheworld.com/api/livestream-redirect/SAUDADE_FMAAC.aac"},
            {"Oldies Internet Radio", "http://162.244.81.98:8140/listen"},
            {"Oxygen The 80s Hits", "https://oxygenmusic.hu:8443/oxygenthe80shits"},
            {"Radio 5 Turkey", "https://radyo.yayin.com.tr/tunein/radiotrc.asx"},
            {"Sláger FM", "http://92.61.114.159:7812/slagerfm256.mp3"},
            {"Radio Dalmacija", "http://shoutcast.pondi.hr:8000/listen.pls"},
            {"Radio Zu", "http://zuicast.digitalag.ro:9420/zu"},
            {"Oriat FM", "http://194.5.152.248:8000/fm"},
            {"Nostalgie New York", "http://c32.radioboss.fm:8139/stream"},
            {"Top Latino", "http://online.radiodifusion.net:8020/stream"},
            {"MegaStarFM", "http://megastar.cope.stream.flumotion.com/cope/megastar.mp3.m3u"},
            {"Sfera 102.2", "http://sfera.live24.gr/sfera4132"},
            {"Radio 10", "http://playerservices.streamtheworld.com/api/livestream-redirect/RADIO10.mp3"},
            {"Radio Tabassum", "http://tabassum.uz:9000/alo_low"},
            {"1980s.FM", "http://hi5.1980s.fm/;stream.mp3"},
            {"Exa FM 104.9", "http://playerservices.streamtheworld.com/pls/XHEXA.pls"},
            {"Mega Hits", "http://provisioning.streamtheworld.com/pls/mega_hits.pls"},
            {"Radio 1 — классические хиты", "http://stream.radioreklama.bg/radio164"},
            {"Hit Radio FFH", "http://mp3.ffh.de/radioffh/hqlivestream.mp3"},
            {"Virgin Radio Romania", "http://virginradio.ro/VirginRadioRomania-live.m3u"},
            {"1.FM - Alternative Rock X Hits Radio", "http://strm112.1.fm/x_mobile_mp3"},
            {"CLASSIC HITS RADIO Italia", "https://classichitsradio.streamingmedia.it/play"},
            {"Libyana Hits FM", "http://proxima.shoutca.st:8946/stream"},
            {"TRANCE by rautemusik", "https://trance-high.rautemusik.fm/?ref=radiobrowser"},
            {"100hitz - Top 40", "http://pureplay.cdnstream1.com/6025_128.mp3?DIST=TuneIn&TGT=TuneIn&maxServers=2&gdpr=0&us_privacy=1YNY"},
            {"Radio Arabella München", "http://rs26.stream24.net/stream?ref=radioarabella.de"},
            {"Radio Kiss Kiss Hits", "http://ice08.fluidstream.net/kk_hits.aac"},
            {"Radio Monaco 98.2", "http://radiomonaco.ice.infomaniak.ch/radiomonaco-128.mp3"},
            {"Instrumental Hits Radio", "http://162.244.81.98:8130/listen"},
            {"Legendy FM", "http://live.legendy.by:8000/legendyfm"},
            {"98.8 Kiss FM", "http://stream.kissfm.de/kissfm/mp3-128/internetradio/"},
            {"Radio Energy", "https://icecast.radiovibes.net/energy"}
        };
        ArrayList<RadioStation> stations = new ArrayList<>();
        for (String[] row : rows) {
            if (row.length == 2 && row[1].startsWith("http")) {
                stations.add(new RadioStation(row[0], row[1]));
            }
        }
        return Collections.unmodifiableList(stations);
    }
}
