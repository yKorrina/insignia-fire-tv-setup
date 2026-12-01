package com.gathin.tvhome;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Spaces the dock row and draws the slightly lighter rounded band behind it, tvOS style. The band spans all
 * columns whatever the number of docked apps, and scrolls with the dock.
 */
public class DockDecoration extends RecyclerView.ItemDecoration {

    static final float DOCK_TOP_DP = 22f;       // extra space above the dock row
    static final float DOCK_BOTTOM_DP = 12f;    // extra space below it
    static final float BAND_PAD_DP = 20f;       // band edge to card edge
    static final float FIRST_ROW_GAP_DP = 22f;  // between the band and the first grid row
    private static final float BAND_RADIUS_DP = 30f;

    private final AppAdapter adapter;
    private final int columns;
    private final float density;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF band = new RectF();

    DockDecoration(AppAdapter adapter, int columns, float density) {
        this.adapter = adapter;
        this.columns = columns;
        this.density = density;
        fill.setColor(0x17FFFFFF);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(density);
        rim.setColor(0x14FFFFFF);
    }

    /** Height of the dock row including its decoration. */
    static int dockRowHeight(int tileH, float density) {
        return tileH + (int) ((DOCK_TOP_DP + 2 * AppAdapter.ITEM_PAD_DP + DOCK_BOTTOM_DP) * density);
    }

    /** Top of the band, measured from the top of the dock row's decorated area. */
    static float bandTopInRow(float density) {
        return (DOCK_TOP_DP + AppAdapter.ITEM_PAD_DP - BAND_PAD_DP) * density;
    }

    @Override
    public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent,
                               @NonNull RecyclerView.State state) {
        int pos = parent.getChildAdapterPosition(view);
        int n = adapter.dockCount();
        if (pos < 0 || n == 0) return;
        if (pos < n) {
            outRect.top = (int) (DOCK_TOP_DP * density);
            outRect.bottom = (int) (DOCK_BOTTOM_DP * density);
        } else if (pos < n + columns) {
            outRect.top = (int) (FIRST_ROW_GAP_DP * density);
        }
    }

    @Override
    public void onDraw(@NonNull Canvas c, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        int n = adapter.dockCount();
        if (n == 0) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            int pos = parent.getChildAdapterPosition(child);
            if (pos < 0 || pos >= n) continue;
            View card = child.findViewById(R.id.card);
            float pad = BAND_PAD_DP * density;
            float half = adapter.gap() / 2f;
            float top = child.getTop() + card.getTop() - pad;
            float bottom = child.getTop() + card.getTop() + card.getHeight() + pad;
            band.set(parent.getPaddingLeft() + half - pad, top,
                    parent.getWidth() - parent.getPaddingRight() - half + pad, bottom);
            float r = BAND_RADIUS_DP * density;
            c.drawRoundRect(band, r, r, fill);
            c.drawRoundRect(band, r, r, rim);
            return;
        }
    }
}
