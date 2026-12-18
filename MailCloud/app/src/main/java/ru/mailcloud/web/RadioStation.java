package ru.mailcloud.web;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;

final class RadioStation {
    final String name;
    final String url;

    private RadioStation(String name, String url) {
        this.name = name;
        this.url = url;
    }

    static List<RadioStation> load(Context context) throws IOException {
        ArrayList<RadioStation> result = new ArrayList<>();
        try (GZIPInputStream gzip = new GZIPInputStream(
                     context.getAssets().open("radio_stations.tsv.gz"));
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(gzip, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int separator = line.indexOf('\t');
                if (separator <= 0 || separator >= line.length() - 1) continue;

                String name = line.substring(0, separator).trim();
                String url = line.substring(separator + 1).trim();
                if (name.isEmpty()) name = "Радио";
                if (!url.startsWith("http://") && !url.startsWith("https://")) continue;
                result.add(new RadioStation(name, url));
            }
        }
        return result;
    }
}
