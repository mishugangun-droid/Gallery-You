package you.gallery;

import android.Manifest;
import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;

public class MainActivity extends Activity {
    static class Item { Uri uri; boolean video; String album; }

    final List<Item> all = new ArrayList<>(), shown = new ArrayList<>();
    final ExecutorService pool = Executors.newFixedThreadPool(4);
    final Handler ui = new Handler(Looper.getMainLooper());
    final LruCache<Uri, Bitmap> cache = new LruCache<Uri, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 6)) {
        protected int sizeOf(Uri k, Bitmap b) { return b.getByteCount(); }
    };
    int tab = 0, pos = -1, scroll = 0;
    String album = null;
    GridView grid;
    int bg, card, accent, onAccent, text;

    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density); }

    int color(int dynamic, int fallback) { return Build.VERSION.SDK_INT >= 31 ? getColor(dynamic) : fallback; }

    void colors() {
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? color(android.R.color.system_neutral1_900, 0xFF1B1B1F) : color(android.R.color.system_neutral1_10, 0xFFFDFBFF);
        card = dark ? color(android.R.color.system_neutral2_800, 0xFF303038) : color(android.R.color.system_accent2_100, 0xFFE2E0F9);
        accent = dark ? color(android.R.color.system_accent1_200, 0xFFBEC2FF) : color(android.R.color.system_accent1_600, 0xFF4E57A9);
        onAccent = dark ? color(android.R.color.system_accent1_800, 0xFF1E2678) : 0xFFFFFFFF;
        text = dark ? 0xFFE4E1E6 : 0xFF1B1B1F;
    }

    GradientDrawable round(int c, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(c);
        d.setCornerRadius(dp(r));
        return d;
    }

    TextView chip(String s, boolean on, Runnable run) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(15);
        t.setTextColor(on ? onAccent : text);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(20), dp(10), dp(20), dp(10));
        t.setBackground(round(on ? accent : card, 24));
        t.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(4), dp(8), dp(4), dp(8));
        t.setLayoutParams(p);
        return t;
    }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        colors();
        String[] perms = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO}
                : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        if (checkSelfPermission(perms[0]) != PackageManager.PERMISSION_GRANTED) requestPermissions(perms, 1);
    }

    @Override protected void onResume() { super.onResume(); load(); }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { load(); }

    void load() {
        all.clear();
        try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"),
                new String[]{"_id", "media_type", "bucket_display_name"}, "media_type IN (1,3)", null, "date_added DESC")) {
            while (c != null && c.moveToNext()) {
                Item i = new Item();
                i.video = c.getInt(1) == 3;
                i.uri = ContentUris.withAppendedId(i.video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
                i.album = c.getString(2) == null ? "Другое" : c.getString(2);
                all.add(i);
            }
        } catch (SecurityException ignored) { }
        if (pos < 0) showGrid();
    }

    void thumb(ImageView v, Uri u) {
        v.setTag(u);
        Bitmap old = cache.get(u);
        v.setImageBitmap(old);
        if (old != null) return;
        pool.execute(() -> {
            if (v.getTag() != u) return;
            try {
                Bitmap bm = getContentResolver().loadThumbnail(u, new Size(360, 360), null);
                cache.put(u, bm);
                ui.post(() -> { if (v.getTag() == u) v.setImageBitmap(bm); });
            } catch (Exception ignored) { }
        });
    }

    void showGrid() {
        pos = -1;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        root.setFitsSystemWindows(true);
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);

        TextView title = new TextView(this);
        title.setText(album == null ? "GalleryYou" : album);
        title.setTextSize(30);
        title.setTextColor(text);
        title.setPadding(dp(20), dp(24), dp(20), dp(8));
        root.addView(title);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(dp(12), 0, dp(12), 0);
        String[] names = {"Фото", "Видео", "Альбомы"};
        for (int i = 0; i < 3; i++) {
            final int n = i;
            tabs.addView(chip(names[i], tab == i, () -> { tab = n; album = null; scroll = 0; showGrid(); }));
        }
        root.addView(tabs);

        final boolean albums = tab == 2 && album == null;
        final LinkedHashMap<String, List<Item>> groups = new LinkedHashMap<>();
        shown.clear();
        for (Item i : all) {
            if (albums) groups.computeIfAbsent(i.album, k -> new ArrayList<>()).add(i);
            else if (tab == 2 ? i.album.equals(album) : i.video == (tab == 1)) shown.add(i);
        }
        final List<String> keys = new ArrayList<>(groups.keySet());

        grid = new GridView(this);
        int width = getResources().getConfiguration().screenWidthDp;
        final int cols = Math.max(2, width / (albums ? 180 : 120));
        grid.setNumColumns(cols);
        grid.setHorizontalSpacing(dp(6));
        grid.setVerticalSpacing(dp(6));
        grid.setPadding(dp(10), dp(4), dp(10), dp(10));
        grid.setClipToPadding(false);
        final int cell = (dp(width) - dp(20) - dp(6) * (cols - 1)) / cols;
        grid.setAdapter(new BaseAdapter() {
            public int getCount() { return albums ? keys.size() : shown.size(); }
            public Object getItem(int p) { return p; }
            public long getItemId(int p) { return p; }
            public View getView(int p, View old, ViewGroup parent) {
                FrameLayout f = new FrameLayout(MainActivity.this);
                f.setLayoutParams(new AbsListView.LayoutParams(-1, cell));
                f.setBackground(round(card, albums ? 28 : 16));
                f.setClipToOutline(true);
                ImageView img = new ImageView(MainActivity.this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                f.addView(img, -1, -1);
                Item it = albums ? groups.get(keys.get(p)).get(0) : shown.get(p);
                thumb(img, it.uri);
                if (albums || it.video) {
                    TextView t = new TextView(MainActivity.this);
                    t.setText(albums ? keys.get(p) + " · " + groups.get(keys.get(p)).size() : "▶");
                    t.setTextColor(onAccent);
                    t.setSingleLine();
                    t.setPadding(dp(12), dp(5), dp(12), dp(5));
                    t.setBackground(round(accent, 20));
                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
                    lp.setMargins(dp(8), dp(8), dp(8), dp(8));
                    f.addView(t, lp);
                }
                return f;
            }
        });
        grid.setOnItemClickListener((a, v, p, id) -> {
            if (albums) { album = keys.get(p); scroll = 0; showGrid(); }
            else { scroll = grid.getFirstVisiblePosition(); open(p); }
        });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        grid.setSelection(scroll);
    }

    void open(int p) {
        if (shown.isEmpty()) { showGrid(); return; }
        pos = Math.max(0, Math.min(shown.size() - 1, p));
        Item it = shown.get(pos);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        if (it.video) {
            VideoView v = new VideoView(this);
            MediaController m = new MediaController(this);
            m.setAnchorView(v);
            v.setMediaController(m);
            v.setVideoURI(it.uri);
            root.addView(v, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            v.start();
        } else {
            ImageView img = new ImageView(this);
            root.addView(img, -1, -1);
            pool.execute(() -> {
                try {
                    Bitmap bm = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), it.uri), (d, info, s) -> {
                        int big = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                        if (big > 3000) d.setTargetSampleSize(big / 3000 + 1);
                    });
                    ui.post(() -> img.setImageBitmap(bm));
                } catch (Exception ignored) { }
            });
        }
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER);
        bar.addView(chip("‹", false, () -> open(pos - 1)));
        bar.addView(chip("Поделиться", true, () -> {
            Intent s = new Intent(Intent.ACTION_SEND).setType(it.video ? "video/*" : "image/*")
                    .putExtra(Intent.EXTRA_STREAM, it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(s, null));
        }));
        if (Build.VERSION.SDK_INT >= 30) bar.addView(chip("Удалить", false, () -> {
            try {
                startIntentSenderForResult(MediaStore.createDeleteRequest(getContentResolver(),
                        Collections.singletonList(it.uri)).getIntentSender(), 2, null, 0, 0, 0);
            } catch (Exception ignored) { }
        }));
        bar.addView(chip("›", false, () -> open(pos + 1)));
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        setContentView(root);
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == 2 && res == RESULT_OK) { pos = -1; load(); }
    }

    @Override public void onBackPressed() {
        if (pos >= 0) showGrid();
        else if (album != null) { album = null; scroll = 0; showGrid(); }
        else super.onBackPressed();
    }
}
