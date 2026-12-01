package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.OvershootInterpolator;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * App tiles. The first {@link #dockCount()} positions are the pinned dock, in the order the user set; the rest
 * is alphabetical. The pinned list is saved on the device and starts from res/values/config.xml (dock_apps).
 *
 * Lists both TV apps (LEANBACK_LAUNCHER) and phone-style apps (LAUNCHER): on Fire OS, Files, Media Player and
 * the Appstore only register the latter.
 */
public class AppAdapter extends RecyclerView.Adapter<AppAdapter.Holder> {

    interface TileListener {
        void onTileFocused(int position, View card);

        /** D-pad keys on a tile. Return true when handled. */
        boolean onTileKey(int position, int keyCode);

        /** Hold OK or press Menu on a tile: pin, unpin, reorder, app info. */
        void onTileMenu(int position, View card);
    }

    static final class Entry {
        final String label;
        final ComponentName component;
        final String pkg;
        final boolean leanback;
        /** The app's 16:9 TV banner, or null: then its icon sits on a tile tinted with its colour. */
        final Drawable banner;
        final Drawable icon;
        int ambient;

        Entry(String label, ComponentName component, boolean leanback, Drawable banner, Drawable icon) {
            this.label = label;
            this.component = component;
            this.pkg = component.getPackageName();
            this.leanback = leanback;
            this.banner = banner;
            this.icon = icon;
        }
    }

    static final float FOCUS_SCALE = 1.08f;
    static final float CORNER_DP = 12f;
    static final float ITEM_PAD_DP = 10f;      // above every card
    static final float NAME_ROOM_DP = 34f;     // below grid cards, for the name

    private final Context ctx;
    private final TileListener listener;
    private final float density;
    private static final String PREFS = "tvhome";
    private static final String PREF_DOCK = "dock";
    private final int maxDock;
    private int dockCount;
    /** Pinned packages in dock order, including any that are not installed right now. */
    private final List<String> pinned = new ArrayList<>();
    /** Never shown as tiles (res/values/config.xml, hidden_apps). */
    private final Set<String> hidden;
    private final List<Entry> items = new ArrayList<>();
    private int tileW, tileH, gap;

    AppAdapter(Context ctx, TileListener listener, int maxDock) {
        this.ctx = ctx;
        this.listener = listener;
        this.maxDock = maxDock;
        this.density = ctx.getResources().getDisplayMetrics().density;
        String saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_DOCK, null);
        pinned.addAll(saved != null
                ? (saved.isEmpty() ? Collections.emptyList() : Arrays.asList(saved.split(",")))
                : Arrays.asList(ctx.getResources().getStringArray(R.array.dock_apps)));
        this.hidden = new HashSet<>(Arrays.asList(ctx.getResources().getStringArray(R.array.hidden_apps)));
        tileW = (int) (192 * density);
        tileH = (int) (108 * density);
        gap = (int) (24 * density);
    }

    /** Card size from the column width; rebinds when it changes. */
    void setTileSize(int w, int h, int gap) {
        if (w == tileW && h == tileH && gap == this.gap) return;
        tileW = w;
        tileH = h;
        this.gap = gap;
        notifyDataSetChanged();
    }

    int tileHeight() {
        return tileH;
    }

    int gap() {
        return gap;
    }

    void reload() {
        PackageManager pm = ctx.getPackageManager();
        Map<String, Entry> byPkg = new LinkedHashMap<>();
        collect(pm, Intent.CATEGORY_LEANBACK_LAUNCHER, true, byPkg);
        collect(pm, Intent.CATEGORY_LAUNCHER, false, byPkg);
        List<Entry> fresh = new ArrayList<>(byPkg.values());
        Collections.sort(fresh, (a, b) -> {
            int fa = pinned.indexOf(a.pkg), fb = pinned.indexOf(b.pkg);
            if (fa >= 0 || fb >= 0) {
                if (fa < 0) return 1;
                if (fb < 0) return -1;
                return Integer.compare(fa, fb);
            }
            return a.label.compareToIgnoreCase(b.label);
        });
        items.clear();
        items.addAll(fresh);
        int docked = 0;
        while (docked < items.size() && pinned.contains(items.get(docked).pkg)) docked++;
        dockCount = Math.min(docked, maxDock);
        notifyDataSetChanged();
    }

    /** One entry per app: its main activity for this category, or the first one found. TV entries win. */
    private void collect(PackageManager pm, String category, boolean leanback, Map<String, Entry> out) {
        Intent probe = new Intent(Intent.ACTION_MAIN).addCategory(category);
        Set<String> fromHere = new HashSet<>();
        for (ResolveInfo ri : pm.queryIntentActivities(probe, 0)) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(ctx.getPackageName()) || hidden.contains(pkg)) continue;
            boolean known = out.containsKey(pkg);
            if (known && !fromHere.contains(pkg)) continue;          // already listed by the TV category
            Intent main = leanback ? pm.getLeanbackLaunchIntentForPackage(pkg) : pm.getLaunchIntentForPackage(pkg);
            ComponentName mc = main != null ? main.getComponent() : null;
            boolean isMain = mc != null && mc.getClassName().equals(ri.activityInfo.name);
            if (known && !isMain) continue;                           // keep the first unless this is the main one
            Drawable banner = ri.activityInfo.loadBanner(pm);
            out.put(pkg, new Entry(String.valueOf(ri.loadLabel(pm)), new ComponentName(pkg, ri.activityInfo.name),
                    leanback, banner, ri.loadIcon(pm)));
            fromHere.add(pkg);
        }
    }

    // ---- dock editing ----------------------------------------------------------------------------

    int dockCount() {
        return dockCount;
    }

    boolean isDocked(int position) {
        return position >= 0 && position < dockCount;
    }

    String pkgAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).pkg : "";
    }

    int positionOf(String pkg) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).pkg.equals(pkg)) return i;
        return -1;
    }

    /** Adds the app to the end of the dock. False when the dock is full. */
    boolean pin(String pkg) {
        if (pinned.contains(pkg)) return true;
        if (dockCount >= maxDock) return false;
        pinned.removeIf(p -> positionOf(p) < 0);   // forget uninstalled pins so they don't hold slots
        pinned.add(pkg);
        saveAndReload();
        return true;
    }

    void unpin(String pkg) {
        pinned.remove(pkg);
        saveAndReload();
    }

    /** Swaps the app with its dock neighbour on the left (-1) or right (+1). */
    void move(String pkg, int delta) {
        int from = positionOf(pkg), to = from + delta;
        if (!isDocked(from) || !isDocked(to)) return;
        int a = pinned.indexOf(pkg), b = pinned.indexOf(items.get(to).pkg);
        if (a < 0 || b < 0) return;
        Collections.swap(pinned, a, b);
        saveAndReload();
    }

    private void saveAndReload() {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(PREF_DOCK, String.join(",", pinned)).apply();
        reload();
    }

    // ---- binding ---------------------------------------------------------------------------------

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app, parent, false);
        return new Holder(v, listener, density);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        Entry e = items.get(position);
        boolean docked = isDocked(position);

        ViewGroup.MarginLayoutParams cl = (ViewGroup.MarginLayoutParams) h.card.getLayoutParams();
        if (cl.width != tileW || cl.height != tileH || cl.getMarginStart() != gap / 2) {
            cl.width = tileW;
            cl.height = tileH;
            cl.setMarginStart(gap / 2);
            h.card.setLayoutParams(cl);
        }
        ViewGroup.MarginLayoutParams nl = (ViewGroup.MarginLayoutParams) h.name.getLayoutParams();
        nl.width = tileW;
        nl.topMargin = tileH + (int) (8 * density);
        nl.setMarginStart(gap / 2);
        h.name.setLayoutParams(nl);
        int pad = (int) (ITEM_PAD_DP * density);
        h.itemView.setPadding(0, pad, 0, docked ? pad : (int) (NAME_ROOM_DP * density));

        h.name.setText(e.label);
        h.name.setVisibility(docked ? View.GONE : View.VISIBLE);   // the dock shows the big name above instead
        h.name.setAlpha(0f);
        h.card.setScaleX(1f);
        h.card.setScaleY(1f);
        h.card.setContentDescription(e.label);
        if (e.banner != null) {
            h.card.setBackground(null);
            h.banner.setImageDrawable(e.banner);
            h.banner.setVisibility(View.VISIBLE);
            h.icon.setImageDrawable(null);
            h.icon.setVisibility(View.GONE);
        } else {
            h.card.setBackground(tileBackground(ambientColorAt(position)));
            h.banner.setImageDrawable(null);
            h.banner.setVisibility(View.GONE);
            h.icon.setImageDrawable(e.icon);
            h.icon.setVisibility(View.VISIBLE);
        }
        h.card.setOnClickListener(v -> launch(e));
        h.card.setOnLongClickListener(v -> {
            int pos = h.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) listener.onTileMenu(pos, v);
            return true;
        });
    }

    /** Icon tiles: a dark gradient in the app's own colour, graphite for grey icons. */
    private static Drawable tileBackground(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        int top, bottom;
        if (hsv[1] < 0.2f) {
            top = 0xFF3A3A3F;
            bottom = 0xFF222226;
        } else {
            float s = Math.min(hsv[1], 0.7f);
            top = Color.HSVToColor(new float[]{hsv[0], s, 0.40f});
            bottom = Color.HSVToColor(new float[]{hsv[0], s, 0.20f});
        }
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
    }

    private void launch(Entry e) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(e.leanback ? Intent.CATEGORY_LEANBACK_LAUNCHER : Intent.CATEGORY_LAUNCHER)
                .setComponent(e.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            ctx.startActivity(i);
        } catch (Exception ex) {
            Toast.makeText(ctx, "Can't open " + e.label, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    String labelAt(int position) {
        return position >= 0 && position < items.size() ? items.get(position).label : "";
    }

    /** A vivid colour sampled from the app's banner (or icon), cached per entry. */
    int ambientColorAt(int position) {
        if (position < 0 || position >= items.size()) return 0xFF444444;
        Entry e = items.get(position);
        if (e.ambient == 0) e.ambient = vividColor(e.banner != null ? e.banner : e.icon);
        return e.ambient;
    }

    private static int vividColor(Drawable live) {
        if (live == null) return 0xFF444444;
        // Draw a private copy: changing the bounds of the drawable an ImageView shows would blank the tile.
        Drawable d = live.getConstantState() != null ? live.getConstantState().newDrawable().mutate() : live;
        Rect saved = new Rect(d.getBounds());
        int n = 12;
        Bitmap bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, n, n);
        d.draw(c);
        d.setBounds(saved);
        float[] hsv = new float[3];
        int best = 0xFF444444;
        float bestScore = -1f;
        long r = 0, g = 0, b = 0, opaque = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int p = bmp.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;       // transparent icon corners
                opaque++;
                r += Color.red(p);
                g += Color.green(p);
                b += Color.blue(p);
                Color.colorToHSV(p, hsv);
                float score = hsv[1] * Math.min(1f, hsv[2] * 1.4f);   // saturated and not too dark
                if (score > bestScore) {
                    bestScore = score;
                    best = p;
                }
            }
        }
        bmp.recycle();
        if (opaque == 0) return 0xFF444444;
        if (bestScore < 0.25f) {   // nearly monochrome (e.g. white): use its average, lifted
            int avg = Color.rgb((int) (r / opaque), (int) (g / opaque), (int) (b / opaque));
            Color.colorToHSV(avg, hsv);
            hsv[2] = Math.max(hsv[2], 0.55f);
            return Color.HSVToColor(hsv);
        }
        Color.colorToHSV(best, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.1f);
        hsv[2] = Math.max(0.5f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final View card;
        final ImageView banner;
        final ImageView icon;
        final TextView name;

        Holder(View v, TileListener listener, float density) {
            super(v);
            card = v.findViewById(R.id.card);
            banner = v.findViewById(R.id.banner);
            icon = v.findViewById(R.id.icon);
            name = v.findViewById(R.id.name);

            final float radius = CORNER_DP * density;
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            card.setClipToOutline(true);

            card.setOnKeyListener((view, keyCode, event) -> {
                if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                int pos = getBindingAdapterPosition();
                if (listener == null || pos == RecyclerView.NO_POSITION) return false;
                if (keyCode == KeyEvent.KEYCODE_MENU) {
                    listener.onTileMenu(pos, view);
                    return true;
                }
                switch (keyCode) {
                    case KeyEvent.KEYCODE_DPAD_UP:
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        return listener.onTileKey(pos, keyCode);
                    default:
                        return false;
                }
            });

            card.setOnFocusChangeListener((view, focused) -> {
                float s = focused ? FOCUS_SCALE : 1.0f;
                view.animate().scaleX(s).scaleY(s)
                        .setDuration(focused ? 280 : 180)
                        .setInterpolator(new OvershootInterpolator(focused ? 1.4f : 0f))
                        .start();
                if (name.getVisibility() == View.VISIBLE) {
                    name.animate().alpha(focused ? 1f : 0f)
                            .translationY(focused ? density * 6f : 0f)
                            .setDuration(220).start();
                }
                int pos = getBindingAdapterPosition();
                if (focused && listener != null && pos != RecyclerView.NO_POSITION) {
                    listener.onTileFocused(pos, view);
                }
            });
        }
    }
}
