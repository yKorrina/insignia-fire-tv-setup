package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.AnimationUtils;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LayoutAnimationController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;

/**
 * Apple TV style home: pitch black, a dock of pinned apps in a lighter band at the bottom, the other apps in a
 * grid below it, and one glass highlight that springs between tiles.
 */
public class MainActivity extends Activity implements AppAdapter.TileListener {

    /** Tiles per row and dock slots (res/values/config.xml, columns). Set in onCreate. */
    static int COLUMNS = 4;
    private static final long MINUTE_MS = 60_000L;
    private static final float TILE_GAP_DP = 24f;
    private static final float DOCK_BOTTOM_MARGIN_DP = 26f;   // band bottom to screen bottom, roughly
    private static final String PREFS = "tvhome";
    private static final String PREF_LAST = "lastFocusedPkg";
    private String liveTvPkg;

    private AppAdapter adapter;
    private RecyclerView grid;
    private FrameLayout root;
    private GlassView glass;
    private View ambient;
    private TextView heroName;
    private GradientDrawable ambientGlow;
    private int ambientColor;
    private boolean heroShown;
    private TextView greeting;
    private ImageView wallpaper;
    private View wallScrim;
    private String wallpaperKey;
    private TextView btnInputs, btnWifi, btnSettings;
    private SpringAnimation springX, springY;
    private float glassTargetX, glassTargetY;
    private boolean glassShown;
    private boolean networkCallbackRegistered;
    private int lastFocused = 0;
    private float density;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final int COLOR_WARN = 0xFFFFB340;   // connected, no internet
    private static final int COLOR_ERROR = 0xFFFF5A52;  // no network
    private static final int[] WIFI_ICONS = {R.drawable.ic_wifi_1, R.drawable.ic_wifi_2, R.drawable.ic_wifi};
    // Refresh the Wi-Fi pill when the connection changes (callbacks, no polling).
    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(@NonNull Network n) { handler.post(MainActivity.this::updateWifiLabel); }
        @Override public void onLost(@NonNull Network n) { handler.post(MainActivity.this::updateWifiLabel); }
        @Override public void onCapabilitiesChanged(@NonNull Network n, @NonNull NetworkCapabilities c) {
            handler.post(MainActivity.this::updateWifiLabel);
        }
        @Override public void onLinkPropertiesChanged(@NonNull Network n, @NonNull LinkProperties p) {
            handler.post(MainActivity.this::updateWifiLabel);
        }
    };
    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            updateGreeting();
            updateWifiLabel();   // signal bars; reads local state only
            handler.postDelayed(this, MINUTE_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        density = getResources().getDisplayMetrics().density;
        COLUMNS = Math.max(1, getResources().getInteger(R.integer.columns));
        liveTvPkg = getString(R.string.live_tv_package).trim();

        root = findViewById(R.id.root);
        glass = findViewById(R.id.glass);
        ambient = findViewById(R.id.ambient);
        heroName = findViewById(R.id.heroName);
        greeting = findViewById(R.id.greeting);
        wallpaper = findViewById(R.id.wallpaper);
        wallScrim = findViewById(R.id.wallScrim);
        btnInputs = findViewById(R.id.btnInputs);
        btnWifi = findViewById(R.id.btnWifi);
        btnSettings = findViewById(R.id.btnSettings);
        ambientGlow = new GradientDrawable();
        ambientGlow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        ambient.setBackground(ambientGlow);

        grid = findViewById(R.id.grid);
        adapter = new AppAdapter(this, this, COLUMNS);
        // Lay out a screen's worth of rows beyond the edges so the next row is focusable before it scrolls in.
        GridLayoutManager glm = new GridLayoutManager(this, COLUMNS) {
            @Override
            protected void calculateExtraLayoutSpace(@NonNull RecyclerView.State state, @NonNull int[] extra) {
                extra[0] = getHeight();
                extra[1] = getHeight();
            }
        };
        // A short dock still ends its row: the last dock tile takes the remaining columns (its card stays left).
        glm.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                int dock = adapter.dockCount();
                return dock > 0 && position == dock - 1 ? COLUMNS - (dock - 1) : 1;
            }
        });
        grid.setLayoutManager(glm);
        grid.setHasFixedSize(true);
        grid.setItemAnimator(null);
        grid.setLayoutAnimation(new LayoutAnimationController(
                AnimationUtils.loadAnimation(this, R.anim.tile_enter), 0.06f));
        grid.addItemDecoration(new DockDecoration(adapter, COLUMNS, density));
        grid.setAdapter(adapter);
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) grid.post(this::layoutGrid);
        });

        // Keep the glass glued to its tile while the grid scrolls.
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (!glassShown) return;
                glassTargetY -= dy;
                if (springY.isRunning()) springY.animateToFinalPosition(glassTargetY);
                else glass.setTranslationY(glassTargetY);
            }
        });

        // Liquid feel: soft springs on the highlight's position.
        springX = new SpringAnimation(glass, DynamicAnimation.TRANSLATION_X);
        springY = new SpringAnimation(glass, DynamicAnimation.TRANSLATION_Y);
        for (SpringAnimation s : new SpringAnimation[]{springX, springY}) {
            s.setSpring(new SpringForce().setStiffness(300f).setDampingRatio(0.62f));
        }

        btnInputs.setOnClickListener(v -> showInputs());
        btnWifi.setOnClickListener(v -> open(new Intent(Settings.ACTION_WIFI_SETTINGS)));
        btnSettings.setOnClickListener(v -> open(new Intent(Settings.ACTION_SETTINGS)));
        btnSettings.setOnLongClickListener(v -> {
            showHomeScreenMenu(v);
            return true;
        });

        // Top bar: Up and the outer ends go nowhere (no falling through to a tile), Down returns to the last tile.
        View.OnKeyListener pillKeys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_UP:
                    return true;
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    focusTile(lastFocused);
                    return true;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (v == btnWifi) btnInputs.requestFocus();
                    else if (v == btnSettings) btnWifi.requestFocus();
                    return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (v == btnInputs) btnWifi.requestFocus();
                    else if (v == btnWifi) btnSettings.requestFocus();
                    return true;
                case KeyEvent.KEYCODE_MENU:
                    if (v == btnSettings) {
                        showHomeScreenMenu(v);
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        };
        btnInputs.setOnKeyListener(pillKeys);
        btnWifi.setOnKeyListener(pillKeys);
        btnSettings.setOnKeyListener(pillKeys);

        // Hide the glass and the dock title when focus leaves the tiles.
        getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((oldF, newF) -> {
            boolean onTile = newF != null && newF.getId() == R.id.card;
            if (!onTile) {
                hideGlass();
                hideHero();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        glassShown = false;
        glass.setAlpha(0f);
        heroShown = false;
        heroName.setAlpha(0f);
        ambient.setAlpha(0f);
        loadWallpaper();
        adapter.reload();
        String lastPkg = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_LAST, null);
        int pos = lastPkg != null ? adapter.positionOf(lastPkg) : -1;
        lastFocused = pos >= 0 ? pos : 0;
        grid.scheduleLayoutAnimation();
        updateGreeting();
        updateWifiLabel();
        handler.postDelayed(minuteTick, MINUTE_MS);
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm != null && !networkCallbackRegistered) {
            try {
                cm.registerDefaultNetworkCallback(networkCallback);
                networkCallbackRegistered = true;
            } catch (Exception ignored) {
            }
        }
        afterLayout(() -> focusTile(lastFocused));
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(minuteTick);
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm != null && networkCallbackRegistered) {
            try {
                cm.unregisterNetworkCallback(networkCallback);
            } catch (IllegalArgumentException ignored) {
            }
            networkCallbackRegistered = false;
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_LAST, adapter.pkgAt(lastFocused)).apply();
    }

    @Override
    public void onBackPressed() {
        // Home screen: Back from the grid returns to the dock; otherwise it goes nowhere.
        if (lastFocused >= adapter.dockCount() && adapter.dockCount() > 0) focusTile(0);
    }

    // ---- layout ----------------------------------------------------------------------------------

    /** Sizes the cards from the column width, parks the dock row at the bottom and places the dock title. */
    private void layoutGrid() {
        int w = grid.getWidth(), h = grid.getHeight();
        if (w == 0 || h == 0) return;
        int inner = w - grid.getPaddingLeft() - grid.getPaddingRight();
        int gap = (int) (TILE_GAP_DP * density);
        int tileW = inner / COLUMNS - gap;
        int tileH = Math.round(tileW * 9f / 16f);
        adapter.setTileSize(tileW, tileH, gap);
        int want = Math.max(0, h - DockDecoration.dockRowHeight(tileH, density) - (int) (DOCK_BOTTOM_MARGIN_DP * density));
        if (grid.getPaddingTop() != want) {
            grid.setPadding(grid.getPaddingLeft(), want, grid.getPaddingRight(), grid.getPaddingBottom());
            // The layout manager keeps its scroll anchor across a padding change: re-anchor the dock at the
            // bottom, then put the glass back on whatever tile has focus.
            ((GridLayoutManager) grid.getLayoutManager()).scrollToPositionWithOffset(0, 0);
            afterLayout(() -> {
                View f = getCurrentFocus();
                RecyclerView.ViewHolder vh = f != null && f.getId() == R.id.card ? grid.findContainingViewHolder(f) : null;
                if (vh == null) return;
                glassShown = false;
                springX.cancel();
                springY.cancel();
                onTileFocused(vh.getBindingAdapterPosition(), f);
            });
        }
        Rect g = new Rect(0, 0, w, h);
        root.offsetDescendantRectToMyCoords(grid, g);
        float bandTop = g.top + want + DockDecoration.bandTopInRow(density);
        float heroX = g.left + grid.getPaddingLeft() + gap / 2f + 2 * density;
        heroName.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        heroName.setX(heroX);
        heroName.setY(bandTop - 18 * density - heroName.getMeasuredHeight());
        // The glow rises from behind the dock title and the left of the band.
        int rw = root.getWidth(), rh = root.getHeight();
        if (rw > 0 && rh > 0) {
            ambientGlow.setGradientCenter((heroX + rw * 0.16f) / rw, (bandTop - 20 * density) / rh);
            ambientGlow.setGradientRadius(rw * 0.42f);
        }
    }

    // ---- glass highlight -------------------------------------------------------------------------

    @Override
    public void onTileFocused(int position, View card) {
        lastFocused = position;
        moveGlassTo(card);
        View item = (View) card.getParent();
        if (adapter.isDocked(position)) {
            // Back to the resting position: dock band at the bottom of the screen.
            RecyclerView.LayoutManager lm = grid.getLayoutManager();
            int dy = (lm != null ? lm.getDecoratedTop(item) : item.getTop()) - grid.getPaddingTop();
            if (Math.abs(dy) > 1) grid.smoothScrollBy(0, dy);
            showHero(position);
        } else {
            hideHero();
            // Scroll just enough that the whole tile, its glass and its name are visible, with air above.
            Rect want = new Rect(0, -(int) (30 * density), item.getWidth(), item.getHeight());
            grid.requestChildRectangleOnScreen(item, want, false);
        }
    }

    private void moveGlassTo(View card) {
        // Tile rect in root coordinates, using layout positions (ignores the scale animation).
        Rect r = new Rect(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, r);
        float pad = 6f * density;        // matches GlassView's glow inset
        float w = card.getWidth() * AppAdapter.FOCUS_SCALE + 2 * pad;
        float h = card.getHeight() * AppAdapter.FOCUS_SCALE + 2 * pad;
        float x = r.exactCenterX() - w / 2f;
        float y = r.exactCenterY() - h / 2f;

        ViewGroup.LayoutParams lp = glass.getLayoutParams();
        if (lp.width != (int) w || lp.height != (int) h) {
            lp.width = (int) w;
            lp.height = (int) h;
            glass.setLayoutParams(lp);
            glass.setRadius(AppAdapter.CORNER_DP * density * AppAdapter.FOCUS_SCALE);
        }
        glassTargetX = x;
        glassTargetY = y;
        if (!glassShown) {
            springX.cancel();
            springY.cancel();
            glass.setTranslationX(x);
            glass.setTranslationY(y);
            glass.animate().alpha(1f).setDuration(180).start();
            glassShown = true;
        } else {
            springX.animateToFinalPosition(x);
            springY.animateToFinalPosition(y);
        }
    }

    private void hideGlass() {
        if (!glassShown) return;
        glassShown = false;
        glass.animate().alpha(0f).setDuration(160).start();
    }

    // ---- dock title and ambient glow ---------------------------------------------------------------

    private void showHero(int position) {
        String label = adapter.labelAt(position);
        int color = adapter.ambientColorAt(position);
        if (!heroShown) {
            heroName.setText(label);   // position is set in layoutGrid (setX/setY)
            heroName.animate().alpha(1f).setDuration(220).start();
            setAmbient(color);
            ambient.animate().alpha(1f).setDuration(600).start();
            heroShown = true;
            return;
        }
        if (!label.contentEquals(heroName.getText())) {
            heroName.animate().alpha(0f).setDuration(90).withEndAction(() -> {
                heroName.setText(label);
                heroName.animate().alpha(1f).setDuration(180).start();
            }).start();
        }
        if (color != ambientColor) {
            ambient.animate().alpha(0.35f).setDuration(180).withEndAction(() -> {
                setAmbient(color);
                ambient.animate().alpha(1f).setDuration(450).start();
            }).start();
        }
    }

    private void setAmbient(int color) {
        ambientColor = color;
        int c = color & 0x00FFFFFF;
        // Soft pool of colour behind the dock title; the rest of the screen stays black.
        ambientGlow.setColors(new int[]{0x4D000000 | c, 0x1A000000 | c, 0x00000000 | c});
    }

    private void hideHero() {
        if (!heroShown) return;
        heroShown = false;
        heroName.animate().alpha(0f).setDuration(160).start();
        ambient.animate().alpha(0f).setDuration(300).start();
    }

    // ---- navigation ------------------------------------------------------------------------------

    /** Deterministic D-pad: Up/Down move exactly one row, Left/Right stop at the row ends. */
    @Override
    public boolean onTileKey(int position, int keyCode) {
        int count = adapter.getItemCount();
        int dock = adapter.dockCount();
        boolean inDock = position < dock;
        int col = inDock ? position : (position - dock) % COLUMNS;
        int target;
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (col == 0) return true;
                target = position - 1;
                break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (inDock ? position == dock - 1 : col == COLUMNS - 1 || position == count - 1) return true;
                target = position + 1;
                break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (inDock || (dock == 0 && position < COLUMNS)) {
                    btnInputs.requestFocus();                  // dock (or top row): up to the top bar
                    return true;
                }
                if (position - dock < COLUMNS) target = Math.min(col, dock - 1);   // first grid row: to the dock
                else target = position - COLUMNS;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (inDock) {
                    if (count == dock) return true;            // nothing below the dock
                    target = Math.min(dock + col, count - 1);
                } else {
                    int lastRowStart = dock + ((count - 1 - dock) / COLUMNS) * COLUMNS;
                    if (position >= lastRowStart) return true; // already on the last row: stay put
                    target = Math.min(position + COLUMNS, count - 1);
                }
                break;
            default:
                return false;
        }
        focusTile(target);
        return true;
    }

    private void focusTile(int position) {
        if (adapter.getItemCount() == 0) {
            btnSettings.requestFocus();
            return;
        }
        final int pos = Math.max(0, Math.min(position, adapter.getItemCount() - 1));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        if (vh != null) {
            vh.itemView.findViewById(R.id.card).requestFocus();
            return;
        }
        // Not laid out (far away): jump there, then focus after the next layout.
        grid.scrollToPosition(pos);
        afterLayout(() -> {
            RecyclerView.ViewHolder h = grid.findViewHolderForAdapterPosition(pos);
            if (h != null) h.itemView.findViewById(R.id.card).requestFocus();
        });
    }

    /** Runs once the grid has laid out (now, if nothing is pending). */
    private void afterLayout(Runnable r) {
        grid.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                grid.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                r.run();
            }
        });
        grid.requestLayout();
    }

    // ---- dock editing ----------------------------------------------------------------------------

    @Override
    public void onTileMenu(int position, View card) {
        String pkg = adapter.pkgAt(position);
        boolean docked = adapter.isDocked(position);
        int dock = adapter.dockCount();
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        int width = (int) (220 * density);
        final PopupWindow popup = new PopupWindow(panel, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));   // needed for Back to dismiss
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setElevation(0f);

        if (docked) {
            addInputRow(rows, popup, R.drawable.ic_unpin, getString(R.string.unpin_from_dock), -1, () -> {
                adapter.unpin(pkg);
                focusAfterLayout(pkg);
            });
            if (position > 0) addInputRow(rows, popup, R.drawable.ic_left, getString(R.string.move_left), -1, () -> {
                adapter.move(pkg, -1);
                focusAfterLayout(pkg);
            });
            if (position < dock - 1) addInputRow(rows, popup, R.drawable.ic_right, getString(R.string.move_right), -1, () -> {
                adapter.move(pkg, 1);
                focusAfterLayout(pkg);
            });
        } else {
            addInputRow(rows, popup, R.drawable.ic_pin, getString(R.string.pin_to_dock), -1, () -> {
                if (adapter.pin(pkg)) focusAfterLayout(pkg);
                else Toast.makeText(this, R.string.dock_full, Toast.LENGTH_SHORT).show();
            });
        }
        addInputRow(rows, popup, R.drawable.ic_info, getString(R.string.app_info), -1, () ->
                open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))));

        // Float the menu just above the tile, centred on it; the dock title steps aside while it's open.
        Rect r = new Rect(0, 0, card.getWidth(), card.getHeight());
        root.offsetDescendantRectToMyCoords(card, r);
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
        int x = (int) (r.exactCenterX() - width / 2f);
        int y = (int) (r.top - 16 * density - panel.getMeasuredHeight());
        heroName.animate().alpha(0f).setDuration(120).start();
        popup.setOnDismissListener(() -> {
            if (adapter.isDocked(lastFocused) && heroShown) heroName.animate().alpha(1f).setDuration(160).start();
        });
        panel.setAlpha(0f);
        panel.setTranslationY(8 * density);
        popup.showAtLocation(root, Gravity.NO_GRAVITY, x, y);
        panel.animate().alpha(1f).translationY(0f).setDuration(200)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        rows.getChildAt(0).requestFocus();
    }

    // Escape hatch on the TV itself: Menu (or hold OK) on the Settings button switches the Home redirect.
    private void showHomeScreenMenu(View anchor) {
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);
        int width = (int) (290 * density);
        final PopupWindow popup = new PopupWindow(panel, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setElevation(0f);
        boolean on = HomeRedirectService.isEnabled(this);
        addInputRow(rows, popup, R.drawable.ic_settings, getString(on ? R.string.use_amazon_home : R.string.use_this_home), -1, () -> {
            if (!HomeRedirectService.setEnabled(this, !on)) {
                Toast.makeText(this, R.string.redirect_needs_permission, Toast.LENGTH_LONG).show();
            }
        });
        popup.showAsDropDown(anchor, anchor.getWidth() - width, (int) (10 * density), Gravity.START);
        rows.getChildAt(0).requestFocus();
    }

    /** After the dock changes, focus the app's new tile once the grid has re-laid out. */
    private void focusAfterLayout(String pkg) {
        hideHero();
        ((GridLayoutManager) grid.getLayoutManager()).getSpanSizeLookup().invalidateSpanIndexCache();
        grid.invalidateItemDecorations();
        afterLayout(() -> focusTile(Math.max(adapter.positionOf(pkg), 0)));
    }

    // ---- top bar ---------------------------------------------------------------------------------

    private static final int[] GREETINGS = {
            R.string.good_morning, R.string.good_afternoon, R.string.good_evening, R.string.good_night};

    // Morning 5-12, afternoon 12-17, evening 17-22, night 22-5.
    private static int dayPart() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 5) return 3;
        if (hour < 12) return 0;
        if (hour < 17) return 1;
        if (hour < 22) return 2;
        return 3;
    }

    private void updateGreeting() {
        String text = getString(GREETINGS[dayPart()]);
        String name = getString(R.string.user_name).trim();
        greeting.setText(name.isEmpty() ? text : text + ", " + name);
    }

    /**
     * Wallpaper: /sdcard/tvhome/wallpaper.jpg (or .png) pushed over adb, else the drawable named in
     * config.xml, else pitch black. Decoded once, downsampled to screen width, only reloaded when it changes.
     */
    private void loadWallpaper() {
        // /sdcard/tvhome is writable over adb; reading it needs READ_EXTERNAL_STORAGE (granted over adb).
        File file = null;
        for (File dir : new File[]{new File(Environment.getExternalStorageDirectory(), "tvhome"), getExternalFilesDir(null)}) {
            if (dir == null || file != null) continue;
            for (String n : new String[]{"wallpaper.jpg", "wallpaper.png"}) {
                File f = new File(dir, n);
                if (f.canRead()) {
                    file = f;
                    break;
                }
            }
        }
        String res = getString(R.string.wallpaper).trim();
        String key = (file != null ? file.getPath() + "@" + file.lastModified() : "") + "|" + res;
        if (key.equals(wallpaperKey)) return;
        wallpaperKey = key;
        Bitmap bmp = file != null ? decodeScaled(file.getPath(), getResources().getDisplayMetrics().widthPixels) : null;
        int id = res.isEmpty() ? 0 : getResources().getIdentifier(res, "drawable", getPackageName());
        if (bmp != null) wallpaper.setImageBitmap(bmp);
        else if (id != 0) wallpaper.setImageResource(id);
        else wallpaper.setImageDrawable(null);
        int vis = bmp != null || id != 0 ? View.VISIBLE : View.GONE;
        wallpaper.setVisibility(vis);
        wallScrim.setVisibility(vis);
    }

    private static Bitmap decodeScaled(String path, int maxWidth) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        if (o.outWidth <= 0) return null;
        int sample = 1;
        while (o.outWidth / (sample * 2) >= maxWidth) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.RGB_565;   // half the memory; photos look the same on a TV
        return BitmapFactory.decodeFile(path, o);
    }

    /** Wi-Fi pill: signal bars and the network name; a coloured dot and text when something is wrong. */
    private void updateWifiLabel() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        Network net = cm != null ? cm.getActiveNetwork() : null;
        NetworkCapabilities caps = net != null ? cm.getNetworkCapabilities(net) : null;
        if (caps == null) {
            setWifiPill(R.drawable.ic_wifi_off, getString(R.string.offline), COLOR_ERROR);
            return;
        }
        boolean online = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            setWifiPill(R.drawable.ic_ethernet, online ? getString(R.string.ethernet) : getString(R.string.no_internet),
                    online ? 0 : COLOR_WARN);
            return;
        }
        WifiManager wm = getApplicationContext().getSystemService(WifiManager.class);
        WifiInfo info = wm != null ? wm.getConnectionInfo() : null;
        int bars = info != null ? WifiManager.calculateSignalLevel(info.getRssi(), WIFI_ICONS.length) : 0;
        if (!online) {
            setWifiPill(WIFI_ICONS[bars], getString(R.string.no_internet), COLOR_WARN);
            return;
        }
        // The name needs the location permission (granted over adb by build-and-install.sh).
        String ssid = info != null ? info.getSSID() : null;
        if (ssid == null || ssid.isEmpty() || WifiManager.UNKNOWN_SSID.equals(ssid)) ssid = getString(R.string.wifi);
        if (ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) ssid = ssid.substring(1, ssid.length() - 1);
        setWifiPill(WIFI_ICONS[bars], ssid, 0);
    }

    private void setWifiPill(int icon, String label, int alertColor) {
        btnWifi.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        btnWifi.setContentDescription(label);
        if (alertColor == 0) {
            btnWifi.setText(label);
            return;
        }
        SpannableString text = new SpannableString("●  " + label);
        text.setSpan(new ForegroundColorSpan(alertColor), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        btnWifi.setText(text);
    }

    private void open(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Not available on this TV", Toast.LENGTH_SHORT).show();
        }
    }

    /** Compact glass dropdown under the Inputs pill: HDMI ports, AV and Live TV, via the TV input framework. */
    private void showInputs() {
        View anchor = btnInputs;
        View panel = getLayoutInflater().inflate(R.layout.popup_inputs, root, false);
        LinearLayout rows = panel.findViewById(R.id.rows);

        int width = Math.max(anchor.getWidth(), (int) (170 * density));
        final PopupWindow popup = new PopupWindow(panel, width, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));   // needed for Back to dismiss
        popup.setOutsideTouchable(true);
        popup.setAnimationStyle(0);
        popup.setElevation(0f);

        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        boolean sawNonHdmi = false;
        if (tim != null) {
            List<TvInputInfo> inputs = new ArrayList<>(tim.getTvInputList());
            // HDMI ports first in port order, then AV and the rest.
            Collections.sort(inputs, (a, b) -> {
                boolean ha = a.getType() == TvInputInfo.TYPE_HDMI, hb = b.getType() == TvInputInfo.TYPE_HDMI;
                if (ha != hb) return ha ? -1 : 1;
                return String.valueOf(a.loadLabel(this)).compareToIgnoreCase(String.valueOf(b.loadLabel(this)));
            });
            for (TvInputInfo info : inputs) {
                if (!info.isPassthroughInput()) continue;
                CharSequence l = info.loadLabel(this);
                String label = l == null ? info.getId() : l.toString();
                boolean hdmi = info.getType() == TvInputInfo.TYPE_HDMI;
                if (hdmi && !label.toUpperCase().contains("HDMI")) label = "HDMI " + label;
                if (info.getType() == TvInputInfo.TYPE_COMPOSITE) label = getString(R.string.av);
                final String id = info.getId();
                int state = tim.getInputState(id);
                if (!hdmi && rows.getChildCount() > 0 && !sawNonHdmi) addSeparator(rows);
                if (!hdmi) sawNonHdmi = true;
                final String title = label;
                // Fire OS reserves its own input switcher for Amazon apps, so play the input in our own TvView.
                addInputRow(rows, popup, hdmi ? R.drawable.ic_input : R.drawable.ic_av, label, state,
                        () -> open(new Intent(this, InputActivity.class)
                                .putExtra(InputActivity.EXTRA_INPUT_ID, id)
                                .putExtra(InputActivity.EXTRA_LABEL, title)));
            }
        }
        Intent liveTv = liveTvIntent();
        if (liveTv != null) {
            final Intent live = liveTv;
            if (rows.getChildCount() > 0) addSeparator(rows);
            addInputRow(rows, popup, R.drawable.ic_livetv, getString(R.string.live_tv), -1, () -> open(live));
        }
        if (rows.getChildCount() == 0) {
            Toast.makeText(this, R.string.no_inputs, Toast.LENGTH_SHORT).show();
            return;
        }

        // Drop in: fade and unfold from the top edge.
        panel.setAlpha(0f);
        panel.setPivotY(0f);
        panel.setScaleY(0.92f);
        panel.setTranslationY(-8 * density);
        popup.showAsDropDown(anchor, 0, (int) (10 * density), Gravity.START);
        panel.animate().alpha(1f).scaleY(1f).translationY(0f).setDuration(220)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        rows.getChildAt(0).requestFocus();
    }

    /**
     * The Live TV app: its launcher entry if it has one, else its channel player (Fire TV's Live TV app only
     * answers "view channels" from the TV input framework). Null when there is none.
     */
    private Intent liveTvIntent() {
        if (liveTvPkg.isEmpty()) return null;
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(liveTvPkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(liveTvPkg);
        if (i != null) return i;
        i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(TvContract.Channels.CONTENT_URI, "vnd.android.cursor.dir/channel")
                .setPackage(liveTvPkg);
        return i.resolveActivity(getPackageManager()) != null ? i : null;
    }

    private void addSeparator(LinearLayout rows) {
        View line = new View(this);
        line.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) density);
        int m = (int) (6 * density), h = (int) (12 * density);
        lp.setMargins(h, m, h, m);
        rows.addView(line, lp);
    }

    private void addInputRow(LinearLayout rows, PopupWindow popup, int iconRes, String title, int state, Runnable action) {
        View row = getLayoutInflater().inflate(R.layout.item_input, rows, false);
        ((ImageView) row.findViewById(R.id.icon)).setImageResource(iconRes);
        ((TextView) row.findViewById(R.id.title)).setText(title);
        TextView status = row.findViewById(R.id.status);
        View dot = row.findViewById(R.id.dot);
        // Only definite states are shown; many TVs report "standby" for every port.
        if (state == TvInputManager.INPUT_STATE_CONNECTED) {
            status.setText(R.string.connected);
            dot.setVisibility(View.VISIBLE);
        } else if (state == TvInputManager.INPUT_STATE_DISCONNECTED) {
            status.setText(R.string.not_connected);
            dot.setVisibility(View.GONE);
        } else {
            status.setVisibility(View.GONE);
            dot.setVisibility(View.GONE);
        }
        row.setOnClickListener(v -> {
            popup.dismiss();
            action.run();
        });
        rows.addView(row);
    }
}
