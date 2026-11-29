package com.example.unifiedplayer;

import java.util.ArrayList;
import java.util.List;

public class PlayQueue {
    public static final List<String> uris = new ArrayList<>();
    public static final List<String> paths = new ArrayList<>();
    public static final List<String> titles = new ArrayList<>();
    public static int start = 0;
    public static long stamp = 0;

    public static void set(List<String> u, List<String> p, List<String> t, int s) {
        uris.clear(); paths.clear(); titles.clear();
        uris.addAll(u); paths.addAll(p); titles.addAll(t);
        start = s;
        stamp++;
    }

    public static void setSingle(String uri, String path, String title) {
        uris.clear(); paths.clear(); titles.clear();
        uris.add(uri); paths.add(path); titles.add(title);
        start = 0;
        stamp++;
    }
}
