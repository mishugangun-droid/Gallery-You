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
    static class Item { Uri uri; boolean video; String album; long date; }

    final List<Item> all = new ArrayList<>(), shown = new ArrayList<>();
    final ExecutorService pool = Executors.newFixedThreadPool(4);
    final Handler ui = new Handler(Looper.getMainLooper());
    final LruCache<Uri, Bitmap> cache = new LruCache<Uri, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 6)) {
        protected int sizeOf(Uri k, Bitmap b) { return b.getByteCount(); }
    };
    int tab = 0, pos = -1, scroll = 0;
    String album = null;
    ListView list;
    int bg, card, accent, onAccent, text, dim;

    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density); }

    int color(int dynamic, int fallback) { return Build.VERSION.SDK_INT >= 31 ? getColor(dynamic) : fallback; }

    void colors() {
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? color(android.R.color.system_neutral1_900, 0xFF141318) : color(android.R.color.system_neutral1_10, 0xFFFDFBFF);
        card = dark ? color(android.R.color.system_neutral1_800, 0xFF211F26) : color(android.R.color.system_accent1_50, 0xFFF2F0FA);
        accent = dark ? color(android.R.color.system_accent2_700, 0xFF454559) : color(android.R.color.system_accent2_100, 0xFFE2E0F9);
        onAccent = dark ? color(android.R.color.system_accent2_100, 0xFFE2E0F9) : color(android.R.color.system_accent2_900, 0xFF1A1A2C);
        text = dark ? 0xFFE6E1E9 : 0xFF1C1B20;
        dim = (text & 0x00FFFFFF) | 0x99000000;
    }

    /** Простые векторные значки: 0 фото, 1 видео, 2 альбомы, 3 назад, 4 поделиться, 5 корзина. */
    View icon(int kind, int c) {
        return new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas g) {
                g.scale(getWidth() / 24f, getHeight() / 24f);
                p.setColor(c); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f);
                p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
                Path a = new Path();
                if (kind == 0) { g.drawRoundRect(3, 4, 21, 20, 4, 4, p); g.drawCircle(8.5f, 9, 1.5f, p); a.moveTo(4, 18); a.lineTo(10, 13); a.lineTo(13, 16); a.lineTo(16, 12); a.lineTo(21, 17); }
                else if (kind == 1) { g.drawRoundRect(3, 5, 21, 19, 4, 4, p); a.moveTo(10, 9); a.lineTo(15, 12); a.lineTo(10, 15); a.close(); }
                else if (kind == 2) { g.drawRoundRect(3, 7, 17, 21, 3, 3, p); a.moveTo(7, 3); a.lineTo(18, 3); a.quadTo(21, 3, 21, 6); a.lineTo(21, 17); }
                else if (kind == 3) { a.moveTo(20, 12); a.lineTo(4, 12); a.moveTo(11, 5); a.lineTo(4, 12); a.lineTo(11, 19); }
                else if (kind == 4) { g.drawCircle(18, 5, 2.5f, p); g.drawCircle(6, 12, 2.5f, p); g.drawCircle(18, 19, 2.5f, p); a.moveTo(8.3f, 11); a.lineTo(15.7f, 6.2f); a.moveTo(8.3f, 13); a.lineTo(15.7f, 17.8f); }
                else if (kind == 6) { g.drawCircle(12, 12, 3, p); g.drawCircle(12, 12, 7, p); for (int k = 0; k < 8; k++) { double r = k * Math.PI / 4; a.moveTo(12 + 7 * (float) Math.cos(r), 12 + 7 * (float) Math.sin(r)); a.lineTo(12 + 9.5f * (float) Math.cos(r), 12 + 9.5f * (float) Math.sin(r)); } }
                else { a.moveTo(4, 7); a.lineTo(20, 7); a.moveTo(9, 7); a.lineTo(9, 4); a.lineTo(15, 4); a.lineTo(15, 7); a.moveTo(6, 7); a.lineTo(7, 20); a.lineTo(17, 20); a.lineTo(18, 7); }
                g.drawPath(a, p);
            }
        };
    }

    /** Нажатие: кнопка растёт, тянется за пальцем, растягивается и пружинит обратно. */
    void springy(View v, Runnable run) {
        final float[] start = new float[2];
        v.setOnTouchListener((view, e) -> {
            float dx = e.getRawX() - start[0], dy = e.getRawY() - start[1];
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    start[0] = e.getRawX(); start[1] = e.getRawY();
                    view.getParent().requestDisallowInterceptTouchEvent(true);
                    view.animate().scaleX(1.14f).scaleY(1.14f).setDuration(220)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
                    break;
                case MotionEvent.ACTION_MOVE:
                    view.animate().cancel();
                    float max = dp(18);
                    float tx = max * (float) Math.tanh(dx / dp(70)), ty = max * (float) Math.tanh(dy / dp(70));
                    float kx = Math.abs(tx) / max, ky = Math.abs(ty) / max;
                    view.setTranslationX(tx); view.setTranslationY(ty);
                    view.setScaleX(1.14f + 0.18f * kx - 0.07f * ky);
                    view.setScaleY(1.14f + 0.18f * ky - 0.07f * kx);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().translationX(0).translationY(0).scaleX(1).scaleY(1).setDuration(550)
                            .setInterpolator(t -> (float) (1 - Math.exp(-6 * t) * Math.cos(13 * t))).start();
                    if (e.getActionMasked() == MotionEvent.ACTION_UP && Math.abs(dx) < dp(60) && Math.abs(dy) < dp(60))
                        view.postDelayed(run, 170);
                    break;
            }
            return true;
        });
    }

    View row(String name, String value, Runnable run) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(16), dp(22), dp(16));
        box.setBackground(round(card, 28));
        box.addView(label(name, 18, text, true));
        box.addView(label(value, 14, dim, false));
        springy(box, run);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(20), dp(6), dp(20), dp(6));
        box.setLayoutParams(p);
        return box;
    }

    TextView label(String s, int sp, int c, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(c); t.setSingleLine();
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    /** Кнопка «значок в пилюле + подпись», как в нижней панели Material 3. */
    View button(int kind, String name, int fg, int pill, Runnable run) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        FrameLayout f = new FrameLayout(this);
        f.setBackground(round(pill, 20));
        f.addView(icon(kind, fg), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        box.addView(f, new LinearLayout.LayoutParams(dp(64), dp(32)));
        TextView t = label(name, 12, fg, true);
        t.setPadding(0, dp(4), 0, 0);
        box.addView(t, new LinearLayout.LayoutParams(-2, -2));
        springy(box, run);
        return box;
    }

    /** Миниатюра со скруглением. */
    View tile(Item it, int radius, Runnable run) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(round(card, radius));
        f.setClipToOutline(true);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(img, -1, -1);
        thumb(img, it.uri);
        if (it.video) {
            FrameLayout play = new FrameLayout(this);
            play.setBackground(round(0x88000000, 16));
            play.addView(icon(1, Color.WHITE), new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.BOTTOM | Gravity.END);
            lp.setMargins(0, 0, dp(6), dp(6));
            f.addView(play, lp);
        }
        f.setOnClickListener(v -> run.run());
        return f;
    }

    GradientDrawable round(int c, int r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(c);
        d.setCornerRadius(dp(r));
        return d;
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
                new String[]{"_id", "media_type", "bucket_display_name", "date_added"}, "media_type IN (1,3)", null, "date_added DESC")) {
            while (c != null && c.moveToNext()) {
                Item i = new Item();
                i.video = c.getInt(1) == 3;
                i.uri = ContentUris.withAppendedId(i.video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
                i.album = c.getString(2) == null ? "Другое" : c.getString(2);
                i.date = c.getLong(3) * 1000;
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

    void bars(int c, boolean lightIcons) {
        getWindow().setStatusBarColor(c);
        getWindow().setNavigationBarColor(c);
        int f = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        getWindow().getDecorView().setSystemUiVisibility(lightIcons ? 0 : f);
    }

    void showGrid() {
        pos = -1;
        boolean dark = Color.luminance(bg) < 0.5f;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        root.setFitsSystemWindows(true);
        bars(bg, dark);

        final boolean albums = tab == 2 && album == null;
        final LinkedHashMap<String, List<Item>> groups = new LinkedHashMap<>();
        shown.clear();
        for (Item i : all) {
            if (tab == 3) break;
            if (albums) groups.computeIfAbsent(i.album, k -> new ArrayList<>()).add(i);
            else if (tab == 2 ? i.album.equals(album) : i.video == (tab == 1)) shown.add(i);
        }

        String[] names = {"Фото", "Видео", "Альбомы", "Настройки"};
        TextView title = label(album == null ? names[tab] : album, 34, text, true);
        title.setPadding(dp(20), dp(28), dp(20), 0);
        root.addView(title);
        TextView sub = label(tab == 3 ? "GalleryYou 0.2.0" : albums ? "Альбомов: " + groups.size() : "Файлов: " + shown.size(), 14, dim, false);
        sub.setPadding(dp(20), dp(2), dp(20), dp(12));
        root.addView(sub);

        final int width = getResources().getConfiguration().screenWidthDp;
        final SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        final int size = prefs.getInt("size", 1);
        final int cols = Math.max(2, width / (albums ? 220 : new int[]{95, 130, 190}[size]));
        final int gap = dp(albums ? 12 : 3), side = dp(albums ? 16 : 8);
        final int cell = (dp(width) - side * 2 - gap * (cols - 1)) / cols;

        // строки списка: заголовок месяца (String) или ряд номеров (List)
        final List<Object> rows = new ArrayList<>();
        final List<String> keys = new ArrayList<>(groups.keySet());
        java.text.SimpleDateFormat month = new java.text.SimpleDateFormat("LLLL yyyy", new Locale("ru"));
        String last = "";
        List<Integer> row = null;
        for (int i = 0; i < (albums ? keys.size() : shown.size()); i++) {
            if (!albums) {
                String m = month.format(new Date(shown.get(i).date));
                if (!m.equals(last)) { last = m; row = null; rows.add(m.substring(0, 1).toUpperCase() + m.substring(1)); }
            }
            if (row == null || row.size() == cols) { row = new ArrayList<>(); rows.add(row); }
            row.add(i);
        }

        list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(new BaseAdapter() {
            public int getCount() { return rows.size(); }
            public Object getItem(int p) { return p; }
            public long getItemId(int p) { return p; }
            @Override public int getViewTypeCount() { return 1; }
            @Override public int getItemViewType(int p) { return IGNORE_ITEM_VIEW_TYPE; }
            public View getView(int p, View old, ViewGroup parent) {
                Object o = rows.get(p);
                if (o instanceof String) {
                    TextView h = label((String) o, 15, text, true);
                    h.setPadding(dp(20), dp(18), dp(20), dp(10));
                    return h;
                }
                LinearLayout line = new LinearLayout(MainActivity.this);
                line.setPadding(side, 0, 0, gap);
                for (Object n : (List<?>) o) {
                    int i = (Integer) n;
                    View v;
                    if (albums) {
                        List<Item> g = groups.get(keys.get(i));
                        LinearLayout box = new LinearLayout(MainActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        Runnable go = () -> { album = keys.get(i); scroll = 0; showGrid(); };
                        box.addView(tile(g.get(0), 28, go), new LinearLayout.LayoutParams(cell, cell));
                        TextView name = label(keys.get(i), 16, text, true);
                        name.setPadding(dp(8), dp(8), dp(8), 0);
                        box.addView(name, new LinearLayout.LayoutParams(cell, -2));
                        TextView num = label(String.valueOf(g.size()), 13, dim, false);
                        num.setPadding(dp(8), 0, 0, dp(8));
                        box.addView(num);
                        v = box;
                    } else v = tile(shown.get(i), 10, () -> { scroll = list.getFirstVisiblePosition(); open(i); });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cell, albums ? -2 : cell);
                    lp.setMargins(0, 0, gap, 0);
                    line.addView(v, lp);
                }
                return line;
            }
        });
        if (tab == 3) {
            LinearLayout set = new LinearLayout(this);
            set.setOrientation(LinearLayout.VERTICAL);
            set.setClipChildren(false);
            set.addView(row("Размер миниатюр", new String[]{"Мелкие", "Средние", "Крупные"}[size] + " · нажмите, чтобы сменить",
                    () -> { prefs.edit().putInt("size", (size + 1) % 3).apply(); showGrid(); }));
            set.addView(row("Донат", "Поддержать автора на DonationAlerts", () -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.donationalerts.com/r/lalqqa"))); }
                catch (Exception e) { Toast.makeText(this, "Нет браузера", Toast.LENGTH_SHORT).show(); }
            }));
            root.addView(set, new LinearLayout.LayoutParams(-1, 0, 1));
        } else root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        if (all.isEmpty() && tab != 3) {
            TextView empty = label("Нет файлов или нет доступа к галерее", 15, dim, false);
            empty.setGravity(Gravity.CENTER);
            root.addView(empty, new LinearLayout.LayoutParams(-1, dp(80)));
        }

        LinearLayout nav = new LinearLayout(this);
        nav.setBackground(round(card, 40));
        nav.setElevation(dp(8));
        nav.setPadding(dp(8), dp(10), dp(8), dp(10));
        nav.setClipChildren(false);
        root.setClipChildren(false);
        for (int i = 0; i < 4; i++) {
            final int n = i;
            nav.addView(button(i == 3 ? 6 : i, names[i], tab == i ? onAccent : dim, tab == i ? accent : 0,
                    () -> { tab = n; album = null; scroll = 0; showGrid(); }), new LinearLayout.LayoutParams(0, -2, 1));
        }
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(Math.min(dp(440), dp(width - 24)), -2);
        np.gravity = Gravity.CENTER_HORIZONTAL;
        np.setMargins(0, dp(6), 0, dp(12));
        root.addView(nav, np);
        setContentView(root);
        list.setSelection(scroll);
    }

    void open(int p) {
        if (shown.isEmpty()) { showGrid(); return; }
        pos = Math.max(0, Math.min(shown.size() - 1, p));
        Item it = shown.get(pos);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);
        bars(Color.BLACK, true);
        if (it.video) {
            VideoView v = new VideoView(this);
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
        bar.setBackground(round(0xE61D1B22, 32));
        bar.setPadding(dp(8), dp(10), dp(8), dp(10));
        bar.setClipChildren(false);
        root.setClipChildren(false);
        bar.addView(button(4, "Поделиться", Color.WHITE, 0x22FFFFFF, () -> {
            Intent s = new Intent(Intent.ACTION_SEND).setType(it.video ? "video/*" : "image/*")
                    .putExtra(Intent.EXTRA_STREAM, it.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(s, null));
        }), new LinearLayout.LayoutParams(dp(110), -2));
        if (Build.VERSION.SDK_INT >= 30) bar.addView(button(5, "Удалить", Color.WHITE, 0x22FFFFFF, () -> {
            try {
                startIntentSenderForResult(MediaStore.createDeleteRequest(getContentResolver(),
                        Collections.singletonList(it.uri)).getIntentSender(), 2, null, 0, 0, 0);
            } catch (Exception ignored) { }
        }), new LinearLayout.LayoutParams(dp(110), -2));

        FrameLayout back = new FrameLayout(this);
        back.setBackground(round(0x99000000, 24));
        back.addView(icon(3, Color.WHITE), new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        springy(back, this::showGrid);

        // свайп листает, нажатие прячет кнопки
        View touch = root.getChildAt(0);
        final float[] down = new float[1];
        touch.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) down[0] = e.getX();
            if (e.getAction() == MotionEvent.ACTION_UP) {
                float dx = e.getX() - down[0];
                if (Math.abs(dx) > dp(60)) open(pos + (dx < 0 ? 1 : -1));
                else if (touch instanceof VideoView) {
                    VideoView vv = (VideoView) touch;
                    if (vv.isPlaying()) vv.pause(); else vv.start();
                } else {
                    int vis = back.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE;
                    back.setVisibility(vis); bar.setVisibility(vis);
                }
            }
            return true;
        });

        FrameLayout.LayoutParams b = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.START);
        b.setMargins(dp(16), dp(16), 0, 0);
        root.addView(back, b);
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        l.setMargins(0, 0, 0, dp(24));
        root.addView(bar, l);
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
