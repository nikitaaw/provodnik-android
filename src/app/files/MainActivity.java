package app.files;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Environment;
import android.media.ThumbnailUtils;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.util.LruCache;
import android.util.Size;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.files.sys.FilesProvider;
import app.files.ui.Ui;

/** Проводник: файлы с /sdcard и выбор приложения, которым открыть файл. */
public class MainActivity extends Activity {

    private static final int REQ_STORAGE = 11;

    private Ui.Palette p;
    private File root;
    private File dir;

    private final List<Entry> all = new ArrayList<Entry>();
    private final List<Entry> shown = new ArrayList<Entry>();

    private LinearLayout header;
    private LinearLayout content;
    private ListView list;
    private EntryAdapter listAdapter;
    private TextView empty;
    private LinearLayout permBox;
    private TextView pathView;
    private TextView title;
    private TextView up;
    private EditText searchBox;
    private boolean searching = false;
    private String query = "";

    private SharedPreferences prefs;
    private boolean thumbs = false;
    private final LruCache<String, Bitmap> thumbCache = new LruCache<String, Bitmap>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return value.getByteCount();
        }
    };
    private final ExecutorService thumbPool = Executors.newFixedThreadPool(2);
    private final Handler uiThread = new Handler(Looper.getMainLooper());
    private boolean loadFailed = false;
    private int sdk;
    private String lastError = "";
    private String sort = "name";
    private boolean hidden = false;

    // ------------------------------------------------------------------ модели

    static final class Entry {
        final File file;
        final String name;
        final boolean isDir;
        final long size;
        final long time;
        final String mime;

        Entry(File f) {
            file = f;
            name = f.getName();
            isDir = f.isDirectory();
            size = isDir ? 0 : f.length();
            time = f.lastModified();
            mime = isDir ? "" : FilesProvider.mimeOf(f);
        }

        static String ext(String name) {
            int dot = name.lastIndexOf('.');
            if (dot <= 0 || dot == name.length() - 1) return "";
            return name.substring(dot + 1).toLowerCase(Locale.ROOT);
        }
    }

    static final class Advice {
        final String ext, kind, apps, search;

        Advice(String ext, String kind, String apps, String search) {
            this.ext = ext;
            this.kind = kind;
            this.apps = apps;
            this.search = search;
        }
    }

    // --------------------------------------------------------------- life cycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTheme(android.R.style.Theme_DeviceDefault_NoActionBar);
        p = Ui.Palette.of(this);
        prefs = getSharedPreferences("files", MODE_PRIVATE);
        sort = prefs.getString("sort", "name");
        hidden = prefs.getBoolean("hidden", false);
        thumbs = prefs.getBoolean("thumbs", false);

        sdk = Build.VERSION.SDK_INT;
        root = pickRoot();
        dir = root;
        log("=== запуск " + appVersion());

        getWindow().setBackgroundDrawable(new ColorDrawable(p.bg));
        getWindow().setStatusBarColor(p.bg);
        getWindow().setNavigationBarColor(p.bg);
        if (!p.dark) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
        buildUi();
        refresh();
    }

    @Override
    protected void onDestroy() {
        thumbPool.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    public void onBackPressed() {
        if (searching) {
            toggleSearch();
        } else if (dir != null && root != null && !dir.equals(root) && dir.getParentFile() != null) {
            openDir(dir.getParentFile());
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        refresh();
    }

    // --------------------------------------------------------------------- вид

    private void buildUi() {
        LinearLayout rootBox = Ui.col(this);
        rootBox.setBackgroundColor(p.bg);

        header = Ui.col(this);
        Ui.pad(header, this, 12, 10, 12, 6);

        LinearLayout row = Ui.row(this);
        up = Ui.text(this, "‹", 24, p.accent);
        up.setGravity(Gravity.CENTER);
        up.setWidth(Ui.dp(this, 28));
        up.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (dir != null && !dir.equals(root)) {
                    openDir(dir.getParentFile());
                }
            }
        });
        row.addView(up);

        title = Ui.bold(this, "Проводник", 15, p.fg);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 6);
        row.addView(title, tlp);

        TextView find = Ui.text(this, "🔍", 15, p.muted);
        find.setPadding(Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 4));
        find.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSearch();
            }
        });
        row.addView(find);

        TextView more = Ui.text(this, "⋮", 18, p.muted);
        more.setGravity(Gravity.CENTER);
        more.setPadding(Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2));
        more.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                menu();
            }
        });
        row.addView(more);
        header.addView(row);

        pathView = Ui.text(this, "", 10, p.muted);
        pathView.setSingleLine(true);
        pathView.setEllipsize(android.text.TextUtils.TruncateAt.START);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = Ui.dp(this, 28);
        header.addView(pathView, plp);

        searchBox = new EditText(this);
        searchBox.setSingleLine(true);
        searchBox.setHint("поиск в папке");
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchBox.setTextColor(p.fg);
        searchBox.setHintTextColor(p.muted);
        searchBox.setBackground(Ui.round(p.surface, this, 8));
        searchBox.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        searchBox.setInputType(InputType.TYPE_CLASS_TEXT);
        searchBox.setVisibility(View.GONE);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString();
                fillList();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(this, 6);
        header.addView(searchBox, slp);

        View line = new View(this);
        line.setBackgroundColor(p.border);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        llp.topMargin = Ui.dp(this, 8);
        header.addView(line);

        // шапка живёт как header списка: без вложенной прокрутки и без весов
        list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setPadding(Ui.dp(this, 6), Ui.dp(this, 0), Ui.dp(this, 6), Ui.dp(this, 16));
        list.setClipToPadding(false);
        list.setItemsCanFocus(true);
        list.addHeaderView(header, null, false);
        listAdapter = new EntryAdapter();
        list.setAdapter(listAdapter);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(p.bg);
        frame.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        empty = Ui.text(this, "", 12, p.muted);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
        empty.setVisibility(View.GONE);
        frame.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        permBox = Ui.col(this);
        permBox.setGravity(Gravity.CENTER);
        Ui.pad(permBox, this, 28, 20, 28, 20);
        permBox.setVisibility(View.GONE);

        TextView permTitle = Ui.bold(this, "проводник не видит файлы", 15, p.fg);
        permTitle.setGravity(Gravity.CENTER);
        permBox.addView(permTitle);

        TextView permText = Ui.text(this,
                "Android скрывает от приложения общую память, пока не разрешите доступ ко всем файлам.",
                12, p.muted);
        permText.setGravity(Gravity.CENTER);
        permText.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 14));
        permBox.addView(permText);

        TextView allow = Ui.text(this, "разрешить доступ", 13, p.accent);
        allow.setGravity(Gravity.CENTER);
        allow.setBackground(Ui.ripple(p.accentSoft, this, 10, p.accentSoft));
        allow.setPadding(Ui.dp(this, 18), Ui.dp(this, 10), Ui.dp(this, 18), Ui.dp(this, 10));
        allow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestAccess();
            }
        });
        permBox.addView(allow);

        frame.addView(permBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        setContentView(frame);

    }

    private void toggleSearch() {
        searching = !searching;
        searchBox.setVisibility(searching ? View.VISIBLE : View.GONE);
        if (searching) {
            searchBox.requestFocus();
            searchBox.setSelection(searchBox.getText().length());
        } else {
            searchBox.setText("");
            query = "";
            fillList();
        }
    }

    // ---------------------------------------------------------------- файлы

    private boolean manageGranted() {
        if (Build.VERSION.SDK_INT < 30) return false;
        try {
            return Environment.isExternalStorageManager();
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean readGranted() {
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 30) return manageGranted();
        return readGranted();
    }

    /** Ищет корень общей памяти, который реально виден и не пуст. */
    private File pickRoot() {
        File primary = Environment.getExternalStorageDirectory();
        List<File> candidates = new ArrayList<File>();
        candidates.add(primary);
        candidates.add(new File("/storage/emulated/0"));
        candidates.add(new File("/sdcard"));
        candidates.add(new File("/storage/self/primary"));
        File best = primary;
        for (File c : candidates) {
            if (c == null) continue;
            try {
                if (!c.isDirectory()) continue;
                File[] fs = c.listFiles();
                log("корень " + c.getAbsolutePath() + ": " + (fs == null ? "null" : fs.length + " эл."));
                if (fs != null && fs.length > 0) return c;
            } catch (Throwable t) {
                log("корень " + c.getAbsolutePath() + ": " + t);
            }
        }
        return best;
    }

    private void requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(new Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(
                            android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (Exception e2) {
                    toast("настройки не открылись");
                }
            }
        } else {
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},
                    REQ_STORAGE);
        }
    }

    private void refresh() {
        boolean access = hasAccess();
        permBox.setVisibility(access ? View.GONE : View.VISIBLE);
        list.setVisibility(access ? View.VISIBLE : View.GONE);
        up.setVisibility(dir != null && !dir.equals(root) ? View.VISIBLE : View.INVISIBLE);
        log("refresh: sdk=" + sdk + " access=" + access
                + " manage=" + manageGranted() + " read=" + readGranted()
                + " root=" + (root == null ? "null" : root.getAbsolutePath()));
        if (!access) {
            pathView.setText("/sdcard");
            title.setText("Проводник");
            empty.setText("нет доступа к файлам");
            empty.setVisibility(View.VISIBLE);
            return;
        }
        if (dir == null || !dir.exists() || !dir.isDirectory()) dir = root;
        title.setText(dir == null || dir.equals(root) ? "Проводник" : dir.getName());
        pathView.setText(friendlyPath(dir));
        load();
        fillList();
    }

    private void openDir(File d) {
        if (d == null) return;
        dir = d;
        query = "";
        if (searchBox != null) searchBox.setText("");
        refresh();
        if (list != null) list.setSelection(0);
    }

    private void load() {
        all.clear();
        loadFailed = false;
        File[] fs = null;
        try {
            fs = dir.listFiles();
        } catch (Throwable t) {
            lastError = String.valueOf(t);
            log("listFiles(" + dir + "): " + t);
        }
        if (fs == null) {
            loadFailed = true;
            return;
        }
        for (File f : fs) {
            if (!hidden && f.getName().startsWith(".")) continue;
            all.add(new Entry(f));
        }
    }

    private void fillList() {
        shown.clear();
        String needle = query.trim().toLowerCase(Locale.ROOT);
        for (Entry e : all) {
            if (needle.isEmpty() || e.name.toLowerCase(Locale.ROOT).contains(needle)) shown.add(e);
        }
        Collections.sort(shown, comparator());
        if (pathView != null) {
            pathView.setText(friendlyPath(dir) + " · " + shown.size() + " эл.");
        }
        listAdapter.notifyDataSetChanged();
        if (shown.isEmpty()) {
            empty.setText(loadFailed ? "нет доступа к этой папке"
                    : needle.isEmpty() ? "папка пустая" : "ничего не найдено");
            empty.setVisibility(View.VISIBLE);
        } else {
            empty.setVisibility(View.GONE);
        }
        log("список: " + shown.size() + " эл., строк на экране " + list.getChildCount());
    }

    private View rowFor(final Entry e) {
        LinearLayout row = Ui.row(this);
        Ui.pad(row, this, 8, 8, 8, 8);
        row.setMinimumHeight(Ui.dp(this, 56));
        row.setBackground(Ui.ripple(Color.TRANSPARENT, this, 10, p.accentSoft));

        FrameLayout slot = new FrameLayout(this);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                Ui.dp(this, 46), Ui.dp(this, 44));
        row.addView(slot, slp);

        boolean media = !e.isDir && (e.mime.startsWith("image/") || e.mime.startsWith("video/"));
        if (thumbs && media) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(Ui.round(p.surface, this, 6));
            iv.setTag(e.file.getAbsolutePath());
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(
                    Ui.dp(this, 40), Ui.dp(this, 40), Gravity.CENTER);
            slot.addView(iv, ilp);
            loadThumb(e, iv);
        } else {
            TextView icon = Ui.text(this, glyphFor(e), 20, p.fg);
            icon.setGravity(Gravity.CENTER);
            slot.addView(icon, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER));
        }

        LinearLayout col = Ui.col(this);
        TextView name = Ui.text(this, e.name, 14, p.fg);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        TextView meta = Ui.text(this, metaFor(e), 10, p.muted);
        meta.setSingleLine(true);
        col.addView(name);
        col.addView(meta);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = Ui.dp(this, 8);
        row.addView(col, clp);

        if (e.isDir) {
            TextView arrow = Ui.text(this, "›", 17, p.muted);
            row.addView(arrow);
        }

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (e.isDir) {
                    openDir(e.file);
                } else {
                    openWith(e.file);
                }
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                fileMenu(e.file);
                return true;
            }
        });
        return row;
    }

    private void loadThumb(final Entry e, final ImageView view) {
        final String path = e.file.getAbsolutePath();
        final String key = path + "@" + e.time;
        Bitmap cached = thumbCache.get(key);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        final String mime = e.mime;
        thumbPool.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = decodeThumb(path, mime);
                if (bmp == null) return;
                thumbCache.put(key, bmp);
                uiThread.post(new Runnable() {
                    @Override
                    public void run() {
                        if (path.equals(view.getTag())) view.setImageBitmap(bmp);
                    }
                });
            }
        });
    }

    private Bitmap decodeThumb(String path, String mime) {
        try {
            if (mime.startsWith("video/")) {
                if (Build.VERSION.SDK_INT >= 29) {
                    return ThumbnailUtils.createVideoThumbnail(
                            new File(path), new Size(160, 160), null);
                }
                return ThumbnailUtils.createVideoThumbnail(
                        path, MediaStore.Video.Thumbnails.MINI_KIND);
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            int sample = 1;
            int w = bounds.outWidth, h = bounds.outHeight;
            while (w / sample > 320 || h / sample > 320) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private Comparator<Entry> comparator() {
        return new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                if (a.isDir != b.isDir) return a.isDir ? -1 : 1;
                if ("date".equals(sort)) return Long.compare(b.time, a.time);
                if ("size".equals(sort)) return Long.compare(b.size, a.size);
                return a.name.compareToIgnoreCase(b.name);
            }
        };
    }

    private String friendlyPath(File f) {
        if (f == null) return "/sdcard";
        String path = f.getAbsolutePath();
        if (root != null) {
            String r = root.getAbsolutePath();
            if (path.equals(r)) return "/sdcard";
            if (path.startsWith(r)) return "/sdcard" + path.substring(r.length());
        }
        return path;
    }

    // ------------------------------------------------------------- открыть чем

    private void openWith(final File f) {
        final String mime = FilesProvider.mimeOf(f);
        final Uri uri = FilesProvider.uriFor(f);
        final Intent view = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        List<ResolveInfo> found;
        try {
            found = getPackageManager().queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY);
        } catch (Exception e) {
            found = new ArrayList<ResolveInfo>();
        }
        final List<ResolveInfo> apps = new ArrayList<ResolveInfo>();
        for (ResolveInfo ri : found) {
            if (ri.activityInfo == null) continue;
            if (getPackageName().equals(ri.activityInfo.packageName)) continue;
            apps.add(ri);
        }

        if (apps.isEmpty()) {
            suggest(f, mime, uri);
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("чем открыть «" + f.getName() + "»")
                .setAdapter(new AppAdapter(apps), new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        if (which < apps.size()) {
                            ResolveInfo ri = apps.get(which);
                            Intent i = new Intent(view);
                            i.setComponent(new ComponentName(ri.activityInfo.packageName,
                                    ri.activityInfo.name));
                            start(i, null);
                        } else if (which == apps.size()) {
                            start(view, "открыть с помощью");
                        } else {
                            share(f, mime, uri);
                        }
                    }
                })
                .setNegativeButton("отмена", null)
                .show();
    }

    private void start(Intent intent, String chooserTitle) {
        try {
            startActivity(chooserTitle == null ? intent : Intent.createChooser(intent, chooserTitle));
        } catch (ActivityNotFoundException e) {
            toast("приложение не открылось");
        } catch (Exception e) {
            toast("не удалось открыть");
        }
    }

    private void share(File f, String mime, Uri uri) {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType(mime)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "поделиться файлом"));
        } catch (Exception e) {
            toast("некому поделиться");
        }
    }

    private void suggest(final File f, final String mime, final Uri uri) {
        final Advice a = advice(f, mime);
        String msg = "На телефоне нет приложения, которое открывает " + a.kind + ".\n\n"
                + "Подойдёт: " + a.apps + ".\n\n"
                + "Установите его — и файл откроется прямо отсюда.";
        new AlertDialog.Builder(this)
                .setTitle("нечем открыть " + a.ext)
                .setMessage(msg)
                .setPositiveButton("Play Маркет", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        store(a.search);
                    }
                })
                .setNeutralButton("F-Droid", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        url("https://search.f-droid.org/?q=" + Uri.encode(a.search));
                    }
                })
                .setNegativeButton("поделиться", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        share(f, mime, uri);
                    }
                })
                .show();
    }

    private void store(String q) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse("market://search?q=" + Uri.encode(q) + "&c=apps")));
        } catch (Exception e) {
            url("https://play.google.com/store/search?q=" + Uri.encode(q) + "&c=apps");
        }
    }

    private void url(String u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
        } catch (Exception e) {
            toast("браузер не открылся");
        }
    }

    private Advice advice(File f, String mime) {
        String ext = Entry.ext(f.getName());
        String dot = ext.isEmpty() ? "этот файл" : "." + ext;

        if ("application/pdf".equals(mime)) {
            return new Advice(dot, "PDF-документы", "PDF-читалка: Adobe Acrobat, PDF Viewer, MuPDF", "pdf reader");
        }
        if (mime.startsWith("image/")) {
            return new Advice(dot, "изображения", "галерея: Google Фото, Simple Gallery, Fossify Gallery", "image viewer");
        }
        if (mime.startsWith("video/")) {
            return new Advice(dot, "видео", "видеоплеер: VLC, MX Player, Just Player", "video player");
        }
        if (mime.startsWith("audio/")) {
            return new Advice(dot, "звук", "аудиоплеер: VLC, Musicolet, Auxio", "music player");
        }
        if ("application/vnd.android.package-archive".equals(mime) || "apk".equals(ext)) {
            return new Advice(dot, "установочные пакеты", "«Файлы» или разрешение ставить приложения из «Проводника»",
                    "file manager apk installer");
        }
        if ("application/zip".equals(mime) || "application/x-rar-compressed".equals(mime)
                || "application/x-7z-compressed".equals(mime) || "application/gzip".equals(mime)
                || "application/x-tar".equals(mime) || "application/x-bzip2".equals(mime)) {
            return new Advice(dot, "архивы", "архиватор: ZArchiver, RAR, 7-Zip", "zip archiver");
        }
        if ("epub".equals(ext) || "fb2".equals(ext) || "mobi".equals(ext)
                || "azw3".equals(ext) || "djvu".equals(ext)) {
            return new Advice(dot, "книги", "читалка: ReadEra, Librera, KOReader", "ebook reader");
        }
        if ("doc".equals(ext) || "docx".equals(ext) || "odt".equals(ext) || "rtf".equals(ext)) {
            return new Advice(dot, "документы", "офисный пакет: WPS Office, Google Документы", "office suite");
        }
        if ("xls".equals(ext) || "xlsx".equals(ext) || "ods".equals(ext) || "csv".equals(ext)) {
            return new Advice(dot, "таблицы", "WPS Office, Google Таблицы", "spreadsheet editor");
        }
        if ("ppt".equals(ext) || "pptx".equals(ext) || "odp".equals(ext)) {
            return new Advice(dot, "презентации", "WPS Office, Google Презентации", "presentation viewer");
        }
        if ("txt".equals(ext) || "md".equals(ext) || "json".equals(ext) || "xml".equals(ext)
                || "html".equals(ext) || "htm".equals(ext) || "log".equals(ext) || "ini".equals(ext)
                || "yml".equals(ext) || "yaml".equals(ext) || "js".equals(ext) || "css".equals(ext)
                || "java".equals(ext) || "py".equals(ext) || "sh".equals(ext) || "cfg".equals(ext)) {
            return new Advice(dot, "текстовые файлы", "редактор: Acode, QuickEdit, Fossify Text Editor",
                    "text editor");
        }
        return new Advice(dot, "файлы этого формата",
                "файловый менеджер с поддержкой формата или само приложение, которое его создало",
                "file opener " + (ext.isEmpty() ? "" : ext));
    }

    // ---------------------------------------------------------------- меню файла

    private void fileMenu(final File f) {
        final boolean isDir = f.isDirectory();
        final List<String> items = new ArrayList<String>();
        items.add("открыть с помощью…");
        if (!isDir) items.add("поделиться");
        items.add("переименовать");
        items.add("удалить");
        items.add("свойства");

        new AlertDialog.Builder(this)
                .setTitle(f.getName())
                .setItems(items.toArray(new String[0]), new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        String pick = items.get(which);
                        if (pick.startsWith("открыть")) {
                            openWith(f);
                        } else if (pick.equals("поделиться")) {
                            share(f, FilesProvider.mimeOf(f), FilesProvider.uriFor(f));
                        } else if (pick.equals("переименовать")) {
                            rename(f);
                        } else if (pick.equals("удалить")) {
                            delete(f);
                        } else {
                            properties(f);
                        }
                    }
                })
                .show();
    }

    private void rename(final File f) {
        final EditText et = new EditText(this);
        et.setText(f.getName());
        et.setSingleLine(true);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setTextColor(p.fg);
        et.setBackground(Ui.round(p.surface, this, 8));
        et.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        LinearLayout box = Ui.col(this);
        Ui.pad(box, this, 18, 8, 18, 0);
        box.addView(et);
        new AlertDialog.Builder(this)
                .setTitle("переименовать")
                .setView(box)
                .setNegativeButton("отмена", null)
                .setPositiveButton("сохранить", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        String name = et.getText().toString().trim();
                        if (name.isEmpty() || name.contains("/")) {
                            toast("недопустимое имя");
                            return;
                        }
                        File to = new File(f.getParentFile(), name);
                        if (to.exists()) {
                            toast("такое имя уже есть");
                            return;
                        }
                        if (f.renameTo(to)) {
                            refresh();
                        } else {
                            toast("не удалось переименовать");
                        }
                    }
                })
                .show();
    }

    private void delete(final File f) {
        new AlertDialog.Builder(this)
                .setTitle("удалить?")
                .setMessage(f.isDirectory()
                        ? "«" + f.getName() + "» и всё, что внутри, будет удалено безвозвратно."
                        : "«" + f.getName() + "» будет удалён безвозвратно.")
                .setNegativeButton("отмена", null)
                .setPositiveButton("удалить", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        if (deleteTree(f)) {
                            toast("удалено");
                            refresh();
                        } else {
                            toast("не удалось удалить");
                        }
                    }
                })
                .show();
    }

    private boolean deleteTree(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteTree(k);
        }
        return f.delete();
    }

    private void properties(File f) {
        SimpleDateFormat df = new SimpleDateFormat("d MMM yyyy, HH:mm", new Locale("ru", "RU"));
        StringBuilder sb = new StringBuilder();
        sb.append(friendlyPath(f)).append("\n\n");
        sb.append("размер: ").append(f.isDirectory() ? "папка" : Formatter.formatShortFileSize(this, f.length())).append("\n");
        sb.append("изменён: ").append(df.format(new Date(f.lastModified()))).append("\n");
        if (!f.isDirectory()) {
            sb.append("тип: ").append(FilesProvider.mimeOf(f)).append("\n");
        }
        sb.append("чтение: ").append(f.canRead() ? "да" : "нет");
        sb.append(" · запись: ").append(f.canWrite() ? "да" : "нет");
        new AlertDialog.Builder(this)
                .setTitle("свойства")
                .setMessage(sb.toString())
                .setPositiveButton("закрыть", null)
                .show();
    }

    // ------------------------------------------------------------------- меню

    private void menu() {
        final List<String> items = new ArrayList<String>();
        items.add("обновить");
        items.add("на /sdcard");
        items.add(("name".equals(sort) ? "✓ " : "") + "по имени");
        items.add(("date".equals(sort) ? "✓ " : "") + "по дате");
        items.add(("size".equals(sort) ? "✓ " : "") + "по размеру");
        items.add(("скрытые файлы: " + (hidden ? "видны" : "скрыты")));
        items.add("миниатюры фото и видео: " + (thumbs ? "вкл" : "выкл"));
        items.add("диагностика");
        if (!hasAccess()) items.add("разрешить доступ");

        new AlertDialog.Builder(this)
                .setTitle("Проводник")
                .setItems(items.toArray(new String[0]), new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        String pick = items.get(which);
                        if (pick.equals("обновить")) {
                            refresh();
                        } else if (pick.equals("на /sdcard")) {
                            openDir(root);
                        } else if (pick.endsWith("по имени")) {
                            sort = "name";
                            save();
                            fillList();
                        } else if (pick.endsWith("по дате")) {
                            sort = "date";
                            save();
                            fillList();
                        } else if (pick.endsWith("по размеру")) {
                            sort = "size";
                            save();
                            fillList();
                        } else if (pick.startsWith("скрытые")) {
                            hidden = !hidden;
                            save();
                            refresh();
                        } else if (pick.startsWith("миниатюры")) {
                            thumbs = !thumbs;
                            save();
                            refresh();
                        } else if (pick.equals("диагностика")) {
                            diagnostics();
                        } else if (pick.equals("разрешить доступ")) {
                            requestAccess();
                        }
                    }
                })
                .show();
    }

    private void log(String s) {
        String line = System.currentTimeMillis() / 1000 + " " + s + "\n";
        List<File> targets = new ArrayList<File>();
        try {
            if (root != null) targets.add(new File(new File(root, "Download"), "provodnik.log"));
        } catch (Throwable ignored) {
        }
        try {
            File ext = getExternalFilesDir(null);
            if (ext != null) targets.add(new File(ext, "provodnik.log"));
        } catch (Throwable ignored) {
        }
        try {
            targets.add(new File(getFilesDir(), "provodnik.log"));
        } catch (Throwable ignored) {
        }
        for (File f : targets) {
            try {
                FileOutputStream out = new FileOutputStream(f, true);
                out.write(line.getBytes("UTF-8"));
                out.close();
                return;
            } catch (Throwable ignored) {
            }
        }
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    private void diagnostics() {
        StringBuilder sb = new StringBuilder();
        sb.append("андроид: ").append(Build.VERSION.RELEASE).append(" (SDK ").append(sdk).append(")\n");
        sb.append("версия приложения: ").append(appVersion()).append("\n");
        sb.append("доступ ко всем файлам: ").append(manageGranted() ? "есть" : "нет").append("\n");
        sb.append("разрешение на чтение: ").append(readGranted() ? "есть" : "нет").append("\n");
        sb.append("корень: ").append(root == null ? "null" : root.getAbsolutePath()).append("\n");
        String[] paths = {"/storage/emulated/0", "/sdcard", "/storage/self/primary"};
        for (String pth : paths) {
            File c = new File(pth);
            String cnt;
            try {
                File[] fs = c.listFiles();
                cnt = fs == null ? "null (" + (c.canRead() ? "читается" : "нет чтения") + ")" : fs.length + " эл.";
            } catch (Throwable t) {
                cnt = t.getClass().getSimpleName();
            }
            sb.append(pth).append(": ").append(cnt).append("\n");
        }
        sb.append("текущая папка: ").append(friendlyPath(dir))
                .append(" · ").append(shown.size()).append(" эл.").append("\n");
        sb.append("список: ").append(list == null ? "-" : list.getWidth() + "x" + list.getHeight());
        sb.append(", видимых строк: ").append(list == null ? "-" : list.getChildCount());
        sb.append(", элементов: ").append(shown.size()).append("\n");
        if (!lastError.isEmpty()) sb.append("ошибка: ").append(lastError).append("\n");
        final String text = sb.toString();
        log("диагностика: " + text.replace("\n", " | "));
        new AlertDialog.Builder(this)
                .setTitle("диагностика")
                .setMessage(text)
                .setPositiveButton("копировать", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int w) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("диагностика", text));
                        toast("скопировано");
                    }
                })
                .setNegativeButton("закрыть", null)
                .show();
    }

    private void save() {
        prefs.edit().putString("sort", sort).putBoolean("hidden", hidden)
                .putBoolean("thumbs", thumbs).apply();
    }

    // ---------------------------------------------------------------- адаптеры

    private String glyphFor(Entry e) {
        if (e.isDir) return "📁";
        String m = e.mime;
        String ext = Entry.ext(e.name);
        if (m.startsWith("image/")) return "🖼";
        if (m.startsWith("video/")) return "🎬";
        if (m.startsWith("audio/")) return "🎵";
        if ("application/pdf".equals(m)) return "📕";
        if ("application/zip".equals(m) || "application/x-rar-compressed".equals(m)
                || "application/x-7z-compressed".equals(m) || "application/gzip".equals(m)
                || "application/x-tar".equals(m)) return "🗜";
        if ("apk".equals(ext)) return "📦";
        if ("epub".equals(ext) || "fb2".equals(ext) || "mobi".equals(ext) || "djvu".equals(ext)) return "📗";
        if (m.startsWith("text/") || "json".equals(ext) || "xml".equals(ext) || "md".equals(ext)
                || "html".equals(ext) || "log".equals(ext)) return "📄";
        return "📃";
    }

    private String metaFor(Entry e) {
        if (e.isDir) return "папка";
        String ext = Entry.ext(e.name).toUpperCase(Locale.ROOT);
        String size = Formatter.formatShortFileSize(this, e.size);
        return (ext.isEmpty() ? "файл" : ext) + " · " + size;
    }

    static final class Holder {
        TextView icon, name, meta, arrow;
    }

    private final class EntryAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int position) {
            return shown.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            return rowFor(shown.get(position));
        }
    }

    private final class AppAdapter extends BaseAdapter {
        private final List<ResolveInfo> apps;

        AppAdapter(List<ResolveInfo> apps) {
            this.apps = apps;
        }

        @Override
        public int getCount() {
            return apps.size() + 2;
        }

        @Override
        public Object getItem(int position) {
            return position < apps.size() ? apps.get(position) : null;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convert, ViewGroup parent) {
            LinearLayout row = Ui.row(MainActivity.this);
            Ui.pad(row, MainActivity.this, 18, 10, 16, 10);
            row.setMinimumHeight(Ui.dp(MainActivity.this, 52));

            ImageView icon = new ImageView(MainActivity.this);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    Ui.dp(MainActivity.this, 32), Ui.dp(MainActivity.this, 32));
            row.addView(icon, ilp);

            LinearLayout col = Ui.col(MainActivity.this);
            TextView name = Ui.text(MainActivity.this, "", 14, p.fg);
            name.setSingleLine(true);
            TextView sub = Ui.text(MainActivity.this, "", 10, p.muted);
            sub.setSingleLine(true);
            col.addView(name);
            col.addView(sub);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = Ui.dp(MainActivity.this, 12);
            row.addView(col, clp);

            if (position < apps.size()) {
                ResolveInfo ri = apps.get(position);
                try {
                    Drawable d = ri.loadIcon(getPackageManager());
                    if (d != null) icon.setImageDrawable(d);
                } catch (Exception ignored) {
                }
                CharSequence label;
                try {
                    label = ri.loadLabel(getPackageManager());
                } catch (Exception e) {
                    label = ri.activityInfo.packageName;
                }
                name.setText(label);
                sub.setText(ri.activityInfo.packageName);
            } else if (position == apps.size()) {
                name.setText("Системный выбор");
                sub.setText("Android спросит сам, чем открыть");
            } else {
                name.setText("Поделиться файлом");
                sub.setText("отправить в другое приложение");
            }
            return row;
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
