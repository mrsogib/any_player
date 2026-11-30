package com.example.unifiedplayer;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.PopupWindow;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.ArrayDeque;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

public class MainActivity extends Activity {
    static class Row {
        boolean header, folder;
        String title, path;
        MediaFile file;
        int count, newCount, directFiles, subFolders;
        long total, newest;
    }

    private ListView listView;
    private TextView titleView, emptyView, crumbView;
    private View crumbBar, fab;
    private PullRefreshLayout pull;
    private ImageButton btnUp, btnPlaySel, btnMore, btnSearch, btnView, btnLink, btnSettings;
    private final List<MediaFile> all = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private RowAdapter adapter;
    private final ArrayDeque<String> nav = new ArrayDeque<>();
    private String query = "";
    private boolean selecting;
    private final Set<String> selected = new HashSet<>();
    private boolean loaded;
    private String themeAtCreate;

    @Override protected void onCreate(Bundle b) {
        Prefs.init(this);
        themeAtCreate = Prefs.str("theme", "amoled");
        Util.applyTheme(this);
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        listView = findViewById(R.id.list);
        titleView = findViewById(R.id.title);
        emptyView = findViewById(R.id.empty);
        crumbBar = findViewById(R.id.crumb_bar);
        crumbView = findViewById(R.id.crumb);
        fab = findViewById(R.id.fab);
        btnUp = findViewById(R.id.btn_up);
        btnPlaySel = findViewById(R.id.btn_play_sel);
        btnMore = findViewById(R.id.btn_more);
        btnSearch = findViewById(R.id.btn_search);
        btnView = findViewById(R.id.btn_view);
        btnLink = findViewById(R.id.btn_link);
        btnSettings = findViewById(R.id.btn_settings);
        adapter = new RowAdapter();
        listView.setAdapter(adapter);

        btnUp.setOnClickListener(v -> onBackPressed());
        btnSearch.setOnClickListener(v -> searchDialog());
        btnView.setOnClickListener(v -> viewMenu(v));
        btnLink.setOnClickListener(v -> linkDialog());
        btnSettings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        btnPlaySel.setOnClickListener(v -> playSelected());
        btnMore.setOnClickListener(this::selectionMenu);
        fab.setOnClickListener(v -> resumeLast());
        pull = findViewById(R.id.pull);
        pull.setOnRefreshListener(this::refresh);
        listView.setDivider(new ColorDrawable(Util.attr(this, R.attr.apDivider)));
        listView.setDividerHeight(Util.dp(this, 1));

        listView.setOnItemClickListener((p, v, pos, id) -> {
            Row r = rows.get(pos);
            if (r.header) return;
            if (selecting) {
                if (r.folder) return;
                String key = r.file.path;
                if (selected.contains(key)) selected.remove(key); else selected.add(key);
                if (selected.isEmpty()) selecting = false;
                refreshBar();
                adapter.notifyDataSetChanged();
                return;
            }
            if (r.folder) { nav.push(r.path); rebuild(); }
            else playFrom(r.file);
        });
        listView.setOnItemLongClickListener((p, v, pos, id) -> {
            Row r = rows.get(pos);
            if (r.header) return true;
            if (r.folder) folderMenu(r);
            else {
                selecting = true;
                selected.add(r.file.path);
                refreshBar();
                adapter.notifyDataSetChanged();
            }
            return true;
        });

        restoreNav();
        askPermissions();
    }

    // remember the folder the user was in, so coming back from the player shows it again
    private void saveNav() {
        List<String> chain = new ArrayList<>(nav);
        Collections.reverse(chain);
        Prefs.putStr("nav_stack", TextUtils.join("\n", chain));
        Prefs.putStr("nav_time", String.valueOf(System.currentTimeMillis()));
    }

    private void restoreNav() {
        String saved = Prefs.str("nav_stack", "");
        long t = 0;
        try { t = Long.parseLong(Prefs.str("nav_time", "0")); } catch (Exception ignored) { }
        if (saved.isEmpty() || System.currentTimeMillis() - t > 30 * 60 * 1000L) return;
        for (String p : saved.split("\n")) if (!p.isEmpty()) nav.push(p);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!themeAtCreate.equals(Prefs.str("theme", "amoled"))) { recreate(); return; }
        if (loaded) rebuild();
    }

    // ------------------------------------------------------------ permissions

    private boolean hasMediaPerm() {
        String p = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_VIDEO
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermissions() {
        if (!hasMediaPerm()) {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{Manifest.permission.READ_MEDIA_VIDEO,
                        Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
            } else {
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
            }
        } else {
            refresh();
            askAllFiles();
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        refresh();
        askAllFiles();
    }

    private void askAllFiles() {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()
                && !Prefs.bool("asked_all_files", false)) {
            Prefs.putBool("asked_all_files", true);
            new AlertDialog.Builder(this).setTitle("All files access")
                    .setMessage("Allow this so subtitle files next to videos load and Rename works.")
                    .setPositiveButton("Allow", (d, w) -> {
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) {
                            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                        }
                    })
                    .setNegativeButton("Not now", null).show();
        }
    }

    private void refresh() {
        new Thread(() -> {
            final List<MediaFile> list = Library.scan(MainActivity.this);
            runOnUiThread(() -> {
                all.clear();
                all.addAll(list);
                loaded = true;
                String cur = nav.peek();
                if (cur != null) {
                    boolean any = false;
                    for (MediaFile f : all) {
                        if (f.folder.equals(cur) || f.folder.startsWith(cur + "/")) { any = true; break; }
                    }
                    if (!any) nav.clear();
                }
                rebuild();
                pull.setRefreshing(false);
            });
        }).start();
    }

    // ----------------------------------------------------------------- data

    private List<MediaFile> visible() {
        boolean showAudio = Prefs.bool("show_audio", true);
        boolean showHidden = Prefs.bool("show_hidden", false);
        Set<String> hid = Prefs.set("hidden_folders");
        List<MediaFile> out = new ArrayList<>();
        for (MediaFile f : all) {
            if (f.audio && !showAudio) continue;
            if (!showHidden && isHidden(f.folder, hid)) continue;
            out.add(f);
        }
        return out;
    }

    private boolean isHidden(String folder, Set<String> hid) {
        for (String x : hid) if (folder.equals(x) || folder.startsWith(x + "/")) return true;
        return false;
    }

    private String rootOf(String path) {
        if (path.startsWith("/storage/emulated/0")) return "/storage/emulated/0";
        if (path.startsWith("/storage/")) {
            int i = path.indexOf('/', 9);
            return i < 0 ? path : path.substring(0, i);
        }
        int i = path.indexOf('/', 1);
        return i < 0 ? path : path.substring(0, i);
    }

    private String rootLabel(String root) {
        if (root.equals("/storage/emulated/0")) return "Internal memory";
        if (root.startsWith("/storage/")) return Util.lastSeg(root);
        return root;
    }

    private String labelOf(String path) {
        return rootOf(path).equals(path) ? rootLabel(path) : Util.lastSeg(path);
    }

    private Comparator<MediaFile> fileComparator() {
        final String by = Prefs.str("sort_by", "name");
        final boolean asc = Prefs.bool("sort_asc", true);
        return (a, b) -> {
            int c;
            switch (by) {
                case "date": c = Long.compare(a.dateAdded, b.dateAdded); break;
                case "size": c = Long.compare(a.size, b.size); break;
                case "length": c = Long.compare(a.duration, b.duration); break;
                default: c = a.name.compareToIgnoreCase(b.name);
            }
            return asc ? c : -c;
        };
    }

    private void sortFolders(List<Row> list) {
        final String by = Prefs.str("sort_by", "name");
        final boolean asc = Prefs.bool("sort_asc", true);
        Collections.sort(list, (a, b) -> {
            int c;
            switch (by) {
                case "date": c = Long.compare(a.newest, b.newest); break;
                case "size": c = Long.compare(a.total, b.total); break;
                case "length": c = Integer.compare(a.count, b.count); break;
                default: c = a.title.compareToIgnoreCase(b.title);
            }
            return asc ? c : -c;
        });
    }

    private boolean isNew(MediaFile f) {
        return Prefs.bool("show_new", true) && !Prefs.played(f.path);
    }

    private Row folderRow(String path, String title, List<MediaFile> inside) {
        Row r = new Row();
        r.folder = true;
        r.path = path;
        r.title = title;
        String prefix = path + "/";
        Set<String> subs = new HashSet<>();
        for (MediaFile f : inside) {
            r.count++;
            r.total += f.size;
            if (f.dateAdded > r.newest) r.newest = f.dateAdded;
            if (isNew(f)) r.newCount++;
            if (f.folder.equals(path)) r.directFiles++;
            else if (f.folder.startsWith(prefix)) {
                String rest = f.folder.substring(prefix.length());
                int i = rest.indexOf('/');
                subs.add(i < 0 ? rest : rest.substring(0, i));
            }
        }
        r.subFolders = subs.size();
        return r;
    }

    private Row fileRow(MediaFile f) {
        Row r = new Row();
        r.file = f;
        r.title = Util.stripExt(f.name);
        return r;
    }

    private Row headerRow(String t) {
        Row r = new Row();
        r.header = true;
        r.title = t;
        return r;
    }

    private void levelRows(List<Row> folders, List<Row> files, List<MediaFile> src, String cur) {
        String prefix = cur + "/";
        LinkedHashMap<String, List<MediaFile>> subs = new LinkedHashMap<>();
        List<MediaFile> here = new ArrayList<>();
        for (MediaFile f : src) {
            if (f.folder.equals(cur)) here.add(f);
            else if (f.folder.startsWith(prefix)) {
                String rest = f.folder.substring(prefix.length());
                int i = rest.indexOf('/');
                String key = prefix + (i < 0 ? rest : rest.substring(0, i));
                List<MediaFile> l = subs.get(key);
                if (l == null) { l = new ArrayList<>(); subs.put(key, l); }
                l.add(f);
            }
        }
        for (Map.Entry<String, List<MediaFile>> e : subs.entrySet())
            folders.add(folderRow(e.getKey(), Util.lastSeg(e.getKey()), e.getValue()));
        Collections.sort(here, fileComparator());
        for (MediaFile f : here) files.add(fileRow(f));
    }

    private void rebuild() {
        rows.clear();
        List<MediaFile> src = visible();
        String mode = Prefs.str("home_mode", "tree");
        String cur = nav.peek();
        String q = query.toLowerCase();

        if (!q.isEmpty()) {
            List<MediaFile> hits = new ArrayList<>();
            for (MediaFile f : src) if (f.name.toLowerCase().contains(q)) hits.add(f);
            Collections.sort(hits, fileComparator());
            for (MediaFile f : hits) rows.add(fileRow(f));
        } else if (cur == null) {
            List<Row> folders = new ArrayList<>();
            List<Row> files = new ArrayList<>();
            if (mode.equals("flat")) {
                LinkedHashMap<String, List<MediaFile>> map = new LinkedHashMap<>();
                for (MediaFile f : src) {
                    List<MediaFile> l = map.get(f.folder);
                    if (l == null) { l = new ArrayList<>(); map.put(f.folder, l); }
                    l.add(f);
                }
                for (Map.Entry<String, List<MediaFile>> e : map.entrySet())
                    folders.add(folderRow(e.getKey(), Util.lastSeg(e.getKey()), e.getValue()));
            } else if (mode.equals("tree")) {
                LinkedHashMap<String, List<MediaFile>> map = new LinkedHashMap<>();
                for (MediaFile f : src) {
                    String root = rootOf(f.folder);
                    List<MediaFile> l = map.get(root);
                    if (l == null) { l = new ArrayList<>(); map.put(root, l); }
                    l.add(f);
                }
                for (Map.Entry<String, List<MediaFile>> e : map.entrySet())
                    folders.add(folderRow(e.getKey(), rootLabel(e.getKey()), e.getValue()));
            } else {
                Set<String> seen = new HashSet<>();
                for (String p : Prefs.set("home_folders")) {
                    List<Row> f1 = new ArrayList<>();
                    List<Row> f2 = new ArrayList<>();
                    levelRows(f1, f2, src, p);
                    for (Row r : f1) if (seen.add(r.path)) folders.add(r);
                    files.addAll(f2);
                }
            }
            sortFolders(folders);
            rows.addAll(folders);
            rows.addAll(files);
        } else if (mode.equals("flat")) {
            List<MediaFile> here = new ArrayList<>();
            for (MediaFile f : src) if (f.folder.equals(cur)) here.add(f);
            Collections.sort(here, fileComparator());
            for (MediaFile f : here) rows.add(fileRow(f));
        } else {
            List<Row> folders = new ArrayList<>();
            List<Row> files = new ArrayList<>();
            levelRows(folders, files, src, cur);
            sortFolders(folders);
            if (!folders.isEmpty()) { rows.add(headerRow("Folders")); rows.addAll(folders); }
            if (!files.isEmpty()) {
                if (!folders.isEmpty()) rows.add(headerRow("Videos"));
                rows.addAll(files);
            }
        }

        saveNav();
        refreshBar();
        if (rows.isEmpty()) {
            emptyView.setVisibility(View.VISIBLE);
            if (!hasMediaPerm()) emptyView.setText("Allow media access to see your videos");
            else if (mode.equals("pinned") && cur == null && query.isEmpty())
                emptyView.setText("No home folders chosen.\nView icon → Choose home folders");
            else emptyView.setText("Nothing here");
        } else emptyView.setVisibility(View.GONE);
        adapter.notifyDataSetChanged();
    }

    private void refreshBar() {
        String cur = nav.peek();
        if (selecting) {
            titleView.setText(selected.size() + " selected");
            btnUp.setVisibility(View.VISIBLE);
            btnPlaySel.setVisibility(View.VISIBLE);
            btnMore.setVisibility(View.VISIBLE);
            btnSearch.setVisibility(View.GONE);
            btnView.setVisibility(View.GONE);
            btnLink.setVisibility(View.GONE);
            btnSettings.setVisibility(View.GONE);
            crumbBar.setVisibility(View.GONE);
            fab.setVisibility(View.GONE);
            return;
        }
        titleView.setText(!query.isEmpty() ? "Search: " + query : cur == null ? "Media" : labelOf(cur));
        btnUp.setVisibility(cur != null || !query.isEmpty() ? View.VISIBLE : View.GONE);
        btnPlaySel.setVisibility(View.GONE);
        btnMore.setVisibility(View.GONE);
        btnSearch.setVisibility(View.VISIBLE);
        btnView.setVisibility(View.VISIBLE);
        btnLink.setVisibility(View.VISIBLE);
        btnSettings.setVisibility(View.VISIBLE);
        fab.setVisibility(View.VISIBLE);
        if (query.isEmpty()) {
            List<String> chain = new ArrayList<>(nav);
            Collections.reverse(chain);
            StringBuilder sb = new StringBuilder("Media");
            for (String p : chain) sb.append(" > ").append(labelOf(p));
            crumbView.setText(sb.toString());
            crumbBar.setVisibility(View.VISIBLE);
        } else crumbBar.setVisibility(View.GONE);
    }

    @Override public void onBackPressed() {
        if (selecting) { selecting = false; selected.clear(); refreshBar(); adapter.notifyDataSetChanged(); }
        else if (!query.isEmpty()) { query = ""; rebuild(); }
        else if (!nav.isEmpty()) { nav.pop(); rebuild(); }
        else super.onBackPressed();
    }

    // ----------------------------------------------------------------- play

    private void playFrom(MediaFile f) {
        if (PlaybackService.alive && f.path.equals(PlaybackService.nowPlaying)) {
            Intent i = new Intent(this, PlayerActivity.class);
            i.putExtra("resume", true);
            startActivity(i);
            return;
        }
        if (!Prefs.bool("auto_next", true)) {
            // "play next automatically" off: a single tap plays only this file, then returns to the list
            List<MediaFile> one = new ArrayList<>();
            one.add(f);
            startPlayer(one, 0);
            return;
        }
        List<MediaFile> files = new ArrayList<>();
        int start = 0;
        for (Row r : rows) {
            if (r.folder || r.header) continue;
            if (r.file == f) start = files.size();
            files.add(r.file);
        }
        startPlayer(files, start);
    }

    private void playSelected() {
        List<MediaFile> files = selectedFiles();
        selecting = false;
        selected.clear();
        refreshBar();
        adapter.notifyDataSetChanged();
        if (!files.isEmpty()) startPlayer(files, 0);
    }

    private void startPlayer(List<MediaFile> files, int start) {
        List<String> u = new ArrayList<>(), p = new ArrayList<>(), t = new ArrayList<>();
        for (MediaFile f : files) { u.add(f.uri); p.add(f.path); t.add(Util.stripExt(f.name)); }
        PlayQueue.set(u, p, t, start);
        Prefs.putStr("last_path", files.get(start).path);
        startActivity(new Intent(this, PlayerActivity.class));
    }

    private void resumeLast() {
        String lp = Prefs.str("last_path", null);
        MediaFile target = null;
        if (lp != null) for (MediaFile f : all) if (f.path.equals(lp)) { target = f; break; }
        if (target == null) {
            Toast.makeText(this, "Nothing played yet", Toast.LENGTH_SHORT).show();
            return;
        }
        List<MediaFile> same = new ArrayList<>();
        for (MediaFile f : all) if (f.folder.equals(target.folder)) same.add(f);
        Collections.sort(same, fileComparator());
        startPlayer(same, Math.max(0, same.indexOf(target)));
    }

    // ---------------------------------------------------------------- menus

    private interface MenuCb { void on(int id); }

    private void showMenuPopup(View anchor, String[] labels, int[] ids, boolean[] dividerBefore, final MenuCb cb) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Util.attr(this, R.attr.apSurface));
        bg.setCornerRadius(Util.dp(this, 8));
        bg.setStroke(Util.dp(this, 1), Util.attr(this, R.attr.apDivider));
        box.setBackground(bg);
        box.setMinimumWidth(Util.dp(this, 220));
        final PopupWindow pw = new PopupWindow(box, ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setBackgroundDrawable(new ColorDrawable(0));
        pw.setElevation(Util.dp(this, 10));
        for (int i = 0; i < labels.length; i++) {
            if (dividerBefore[i]) {
                View dv = new View(this);
                dv.setBackgroundColor(Util.attr(this, R.attr.apDivider));
                box.addView(dv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Util.dp(this, 1)));
            }
            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setTextSize(16);
            tv.setTextColor(Util.attr(this, R.attr.apText));
            tv.setPadding(Util.dp(this, 18), Util.dp(this, 13), Util.dp(this, 18), Util.dp(this, 13));
            final int id = ids[i];
            tv.setOnClickListener(x -> { pw.dismiss(); cb.on(id); });
            box.addView(tv);
        }
        pw.showAsDropDown(anchor, 0, 0, Gravity.END);
    }

    private void viewMenu(View anchor) {
        String mode = Prefs.str("home_mode", "tree");
        String by = Prefs.str("sort_by", "name");
        String[] labels = {
                "Tree view",
                "Folder view",
                "Sort by title", "Sort by date", "Sort by length", "Sort by size",
                Prefs.bool("sort_asc", true) ? "Order: Ascending" : "Order: Descending"};
        labels[0] = (mode.equals("flat") ? "" : "✓ ") + "Tree view";
        labels[1] = (mode.equals("flat") ? "✓ " : "") + "Folder view";
        labels[2] = (by.equals("name") ? "✓ " : "") + "Sort by title";
        labels[3] = (by.equals("date") ? "✓ " : "") + "Sort by date";
        labels[4] = (by.equals("length") ? "✓ " : "") + "Sort by length";
        labels[5] = (by.equals("size") ? "✓ " : "") + "Sort by size";
        int[] ids = {1, 2, 11, 12, 13, 14, 15};
        boolean[] div = {false, false, true, false, false, false, false};
        showMenuPopup(anchor, labels, ids, div, id -> {
            switch (id) {
                case 1: Prefs.putStr("home_mode", "tree"); nav.clear(); break;
                case 2: Prefs.putStr("home_mode", "flat"); nav.clear(); break;
                case 11: Prefs.putStr("sort_by", "name"); break;
                case 12: Prefs.putStr("sort_by", "date"); break;
                case 13: Prefs.putStr("sort_by", "length"); break;
                case 14: Prefs.putStr("sort_by", "size"); break;
                case 15: Prefs.putBool("sort_asc", !Prefs.bool("sort_asc", true)); break;
            }
            rebuild();
        });
    }

    private void selectionMenu(View v) {
        PopupMenu pm = new PopupMenu(this, v);
        pm.getMenu().add(0, 10, 0, "Select all");
        pm.getMenu().add(0, 11, 1, "Share");
        if (selected.size() == 1) {
            pm.getMenu().add(0, 12, 2, "Rename");
            pm.getMenu().add(0, 13, 3, "Properties");
        }
        pm.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 10:
                    for (Row r : rows) if (!r.folder && !r.header) selected.add(r.file.path);
                    refreshBar(); adapter.notifyDataSetChanged(); break;
                case 11: shareSelected(); break;
                case 12: renameSelected(); break;
                case 13: propertiesSelected(); break;
            }
            return true;
        });
        pm.show();
    }

    private void searchDialog() {
        final EditText et = new EditText(this);
        et.setHint("Search by name");
        et.setText(query);
        et.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("Search").setView(et)
                .setPositiveButton("Search", (d, w) -> { query = et.getText().toString().trim(); rebuild(); })
                .setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------- online link

    private void linkDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Util.dp(this, 20);
        box.setPadding(pad, Util.dp(this, 8), pad, 0);
        final EditText et = new EditText(this);
        et.setHint("Paste a video link");
        et.setInputType(InputType.TYPE_TEXT_VARIATION_URI);
        et.setSingleLine(true);
        box.addView(et);
        String recent = Prefs.str("recent_urls", "");
        for (final String u : recent.split("\n")) {
            if (u.isEmpty()) continue;
            TextView tv = new TextView(this);
            tv.setText(u);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            tv.setTextColor(Util.attr(this, R.attr.apText2));
            tv.setPadding(0, Util.dp(this, 10), 0, Util.dp(this, 10));
            tv.setOnClickListener(v -> et.setText(u));
            box.addView(tv);
        }
        final AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Play online link").setView(box)
                .setPositiveButton("Play", null).setNeutralButton("Paste", null)
                .setNegativeButton("Cancel", null).create();
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData cd = cm != null ? cm.getPrimaryClip() : null;
            if (cd != null && cd.getItemCount() > 0) et.setText(cd.getItemAt(0).coerceToText(this).toString().trim());
        });
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String raw = et.getText().toString().trim();
            if (raw.isEmpty()) return;
            final String link = raw.contains("://") ? raw : "https://" + raw;
            if (isPageLink(link)) {
                new AlertDialog.Builder(this).setTitle("This is a web page link")
                        .setMessage("YouTube, Facebook and similar sites do not give a playable video file at this address, "
                                + "so Any Player cannot open them. Use a direct video link (usually ending in .mp4, .mkv, .m3u8 or .mpd).")
                        .setPositiveButton("Try anyway", (d2, w2) -> { dlg.dismiss(); playLink(link); })
                        .setNegativeButton("Cancel", null).show();
                return;
            }
            dlg.dismiss();
            playLink(link);
        });
    }

    private boolean isPageLink(String link) {
        String host = Uri.parse(link).getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.US);
        String[] sites = {"youtube.com", "youtu.be", "facebook.com", "fb.watch", "fb.com", "instagram.com",
                "tiktok.com", "twitter.com", "x.com", "vimeo.com", "dailymotion.com", "twitch.tv"};
        for (String s : sites) if (host.equals(s) || host.endsWith("." + s)) return true;
        return false;
    }

    private void playLink(String link) {
        saveRecent(link);
        Uri uri = Uri.parse(link);
        String name = uri.getLastPathSegment() != null ? uri.getLastPathSegment() : link;
        PlayQueue.setSingle(link, null, name);
        startActivity(new Intent(this, PlayerActivity.class));
    }

    private void saveRecent(String link) {
        List<String> list = new ArrayList<>();
        list.add(link);
        for (String u : Prefs.str("recent_urls", "").split("\n")) {
            if (!u.isEmpty() && !u.equals(link) && list.size() < 8) list.add(u);
        }
        Prefs.putStr("recent_urls", TextUtils.join("\n", list));
    }

    // ----------------------------------------------------------- folders

    private void folderMenu(final Row r) {
        final boolean pinned = Prefs.set("home_folders").contains(r.path);
        final String[] items = {"Hide folder", pinned ? "Remove from home folders" : "Add to home folders"};
        new AlertDialog.Builder(this).setTitle(r.title).setItems(items, (d, w) -> {
            if (w == 0) {
                Set<String> s = Prefs.set("hidden_folders");
                s.add(r.path);
                Prefs.putSet("hidden_folders", s);
                Toast.makeText(this, "Hidden. Settings → List → Show hidden folders", Toast.LENGTH_LONG).show();
            } else {
                Set<String> s = Prefs.set("home_folders");
                if (pinned) s.remove(r.path); else s.add(r.path);
                Prefs.putSet("home_folders", s);
            }
            rebuild();
        }).show();
    }

    private void chooseHomeFolders() {
        TreeSet<String> cand = new TreeSet<>();
        for (MediaFile f : visible()) {
            String root = rootOf(f.folder);
            String p = f.folder;
            while (p != null && p.length() > root.length()) {
                cand.add(p);
                int i = p.lastIndexOf('/');
                p = i > 0 ? p.substring(0, i) : null;
            }
        }
        final List<String> paths = new ArrayList<>(cand);
        if (paths.isEmpty()) { Toast.makeText(this, "No folders yet", Toast.LENGTH_SHORT).show(); return; }
        final Set<String> cur = Prefs.set("home_folders");
        final String[] labels = new String[paths.size()];
        final boolean[] checked = new boolean[paths.size()];
        for (int i = 0; i < paths.size(); i++) {
            String p = paths.get(i);
            String root = rootOf(p);
            labels[i] = (root.equals("/storage/emulated/0") ? "" : rootLabel(root) + ": ") + p.substring(root.length() + 1);
            checked[i] = cur.contains(p);
        }
        new AlertDialog.Builder(this).setTitle("Home folders")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("OK", (d, w) -> {
                    Set<String> s = new HashSet<>();
                    for (int i = 0; i < paths.size(); i++) if (checked[i]) s.add(paths.get(i));
                    Prefs.putSet("home_folders", s);
                    Prefs.putStr("home_mode", "pinned");
                    nav.clear();
                    rebuild();
                }).setNegativeButton("Cancel", null).show();
    }

    // ---------------------------------------------------------- file actions

    private List<MediaFile> selectedFiles() {
        List<MediaFile> out = new ArrayList<>();
        for (Row r : rows) if (!r.folder && !r.header && selected.contains(r.file.path)) out.add(r.file);
        return out;
    }

    private void shareSelected() {
        List<MediaFile> files = selectedFiles();
        if (files.isEmpty()) return;
        Intent i;
        if (files.size() == 1) {
            i = new Intent(Intent.ACTION_SEND);
            i.putExtra(Intent.EXTRA_STREAM, Uri.parse(files.get(0).uri));
        } else {
            i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            ArrayList<Uri> uris = new ArrayList<>();
            for (MediaFile f : files) uris.add(Uri.parse(f.uri));
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        i.setType("video/*");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Share"));
    }

    private void renameSelected() {
        List<MediaFile> files = selectedFiles();
        if (files.size() != 1) return;
        final MediaFile f = files.get(0);
        final EditText et = new EditText(this);
        et.setText(Util.stripExt(f.name));
        new AlertDialog.Builder(this).setTitle("Rename").setView(et)
                .setPositiveButton("OK", (d, w) -> {
                    String nn = et.getText().toString().trim();
                    if (nn.isEmpty()) return;
                    String ext = f.name.contains(".") ? f.name.substring(f.name.lastIndexOf('.')) : "";
                    File from = new File(f.path);
                    File to = new File(from.getParentFile(), nn + ext);
                    if (to.exists()) { Toast.makeText(this, "Name already exists", Toast.LENGTH_SHORT).show(); return; }
                    if (from.renameTo(to)) {
                        MediaScannerConnection.scanFile(this, new String[]{from.getAbsolutePath(), to.getAbsolutePath()},
                                null, (path, uri) -> runOnUiThread(this::refresh));
                        selecting = false;
                        selected.clear();
                        refreshBar();
                    } else Toast.makeText(this, "Rename failed (allow All files access)", Toast.LENGTH_LONG).show();
                }).setNegativeButton("Cancel", null).show();
    }

    private void propertiesSelected() {
        List<MediaFile> files = selectedFiles();
        if (files.size() != 1) return;
        MediaFile f = files.get(0);
        StringBuilder sb = new StringBuilder();
        sb.append("Name: ").append(f.name).append("\nPath: ").append(f.path)
                .append("\nSize: ").append(Util.size(f.size))
                .append("\nDuration: ").append(Util.time(f.duration));
        if (!f.audio && f.width > 0) sb.append("\nResolution: ").append(f.width).append("x").append(f.height);
        new AlertDialog.Builder(this).setTitle("Properties").setMessage(sb.toString())
                .setPositiveButton("Close", null).show();
    }

    // -------------------------------------------------------------- adapter

    private class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int i) { return rows.get(i).header ? 1 : 0; }
        @Override public boolean isEnabled(int i) { return !rows.get(i).header; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            Row r = rows.get(i);
            if (r.header) {
                TextView tv;
                if (v instanceof TextView) tv = (TextView) v;
                else {
                    tv = new TextView(MainActivity.this);
                    tv.setTextSize(15);
                    tv.setTextColor(Util.attr(MainActivity.this, R.attr.apText));
                    tv.setPadding(Util.dp(MainActivity.this, 16), Util.dp(MainActivity.this, 14),
                            Util.dp(MainActivity.this, 16), Util.dp(MainActivity.this, 6));
                }
                tv.setText(r.title);
                return tv;
            }
            if (v == null) v = LayoutInflater.from(MainActivity.this).inflate(R.layout.row_item, parent, false);
            View box = v.findViewById(R.id.thumb_box);
            ImageView thumb = v.findViewById(R.id.thumb);
            TextView dur = v.findViewById(R.id.dur);
            ProgressBar prog = v.findViewById(R.id.prog);
            TextView badge = v.findViewById(R.id.count_badge);
            TextView title = v.findViewById(R.id.title);
            TextView newTag = v.findViewById(R.id.new_tag);
            TextView sub = v.findViewById(R.id.sub);
            TextView pill = v.findViewById(R.id.pill);
            TextView played = v.findViewById(R.id.played);

            title.setText(r.title);
            ViewGroup.LayoutParams lp = box.getLayoutParams();
            if (r.folder) {
                lp.width = Util.dp(MainActivity.this, 84);
                box.setLayoutParams(lp);
                thumb.setTag(-1L);
                thumb.setBackgroundColor(0);
                thumb.setPadding(Util.dp(MainActivity.this, 6), Util.dp(MainActivity.this, 6),
                        Util.dp(MainActivity.this, 6), Util.dp(MainActivity.this, 6));
                thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
                thumb.setImageResource(R.drawable.ic_folder);
                thumb.setColorFilter(0xFF454C57);
                dur.setVisibility(View.GONE);
                prog.setVisibility(View.GONE);
                newTag.setVisibility(View.GONE);
                played.setVisibility(View.GONE);
                title.setTypeface(null, Typeface.NORMAL);
                title.setTextColor(Util.attr(MainActivity.this, R.attr.apText));
                if (r.newCount > 0) {
                    badge.setVisibility(View.VISIBLE);
                    badge.setText(r.newCount > 99 ? "99+" : String.valueOf(r.newCount));
                } else badge.setVisibility(View.GONE);
                List<String> parts = new ArrayList<>();
                if (r.directFiles > 0) parts.add(r.directFiles + (r.directFiles == 1 ? " media file" : " media files"));
                if (r.subFolders > 0) parts.add(r.subFolders + (r.subFolders == 1 ? " folder" : " folders"));
                sub.setText(TextUtils.join(", ", parts));
                pill.setVisibility(View.VISIBLE);
                pill.setText(Util.size(r.total));
                v.setBackgroundColor(0);
            } else {
                MediaFile f = r.file;
                lp.width = Util.dp(MainActivity.this, 128);
                box.setLayoutParams(lp);
                badge.setVisibility(View.GONE);
                thumb.setTag(f.id);
                thumb.setPadding(0, 0, 0, 0);
                thumb.setBackgroundColor(Util.attr(MainActivity.this, R.attr.apSurface));
                if (f.audio) {
                    thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                    thumb.setImageResource(R.drawable.ic_audio);
                    thumb.setColorFilter(Util.attr(MainActivity.this, R.attr.apText2));
                } else {
                    thumb.clearColorFilter();
                    thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    if (Prefs.bool("thumbs", true)) ThumbLoader.load(MainActivity.this, f.id, thumb);
                    else thumb.setImageDrawable(null);
                }
                dur.setVisibility(View.VISIBLE);
                dur.setText(Util.time(f.duration));
                long pos = Prefs.getPos(f.path);
                if (pos > 0 && f.duration > 0) {
                    prog.setVisibility(View.VISIBLE);
                    prog.setMax(1000);
                    prog.setProgress((int) Math.min(1000, pos * 1000 / f.duration));
                } else prog.setVisibility(View.GONE);
                newTag.setVisibility(isNew(f) ? View.VISIBLE : View.GONE);
                boolean isLast = f.path.equals(Prefs.str("last_path", null));
                long doneAt = Prefs.getDone(f.path);
                boolean done = doneAt > 0 && System.currentTimeMillis() - doneAt < 12L * 3600 * 1000;
                title.setTypeface(null, isLast ? Typeface.ITALIC : Typeface.NORMAL);
                title.setTextColor(done ? Util.attr(MainActivity.this, R.attr.apText2)
                        : isLast ? 0xFF4F8DF7 : Util.attr(MainActivity.this, R.attr.apText));
                long at = Prefs.getPlayedAt(f.path);
                if (at > 0) {
                    played.setVisibility(View.VISIBLE);
                    played.setText("Played " + new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.US).format(new Date(at)));
                } else played.setVisibility(View.GONE);
                sub.setText(!f.audio && f.width > 0 ? f.width + "x" + f.height : (f.audio ? "Audio" : ""));
                pill.setVisibility(View.VISIBLE);
                pill.setText(Util.size(f.size));
                v.setBackgroundColor(selected.contains(f.path) ? 0x334CAF50 : 0);
            }
            return v;
        }
    }
}
