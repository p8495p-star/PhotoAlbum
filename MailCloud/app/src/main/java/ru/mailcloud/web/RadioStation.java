package ru.mailcloud.web;

import android.content.Context;

import java.util.ArrayList;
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
        ArrayList<RadioStation> stations = new ArrayList<>();
        for (RadioStationCatalog.Entry entry : RadioStationCatalog.entries()) {
            stations.add(new RadioStation(entry.name, entry.url));
        }
        return Collections.unmodifiableList(stations);
    }
}
