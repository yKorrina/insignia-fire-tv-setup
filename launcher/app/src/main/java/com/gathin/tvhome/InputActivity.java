package com.gathin.tvhome;

import android.app.Activity;
import android.graphics.Color;
import android.media.tv.TvContract;
import android.media.tv.TvInputManager;
import android.media.tv.TvView;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Full-screen player for an HDMI / AV input, through the TV input framework (TvView). Fire OS keeps its own input
 * switcher behind Amazon-only permissions, so the launcher plays the input itself. Back or Home leaves it.
 *
 * Keeps the screen awake while an active video signal is present so Fire OS does not trigger its 20-minute idle
 * sleep timer during HDMI playback, and releases the wake lock when the signal drops/disconnects so the TV can
 * auto-sleep normally.
 */
public class InputActivity extends Activity {

    static final String EXTRA_INPUT_ID = "input_id";
    static final String EXTRA_LABEL = "label";

    private FrameLayout root;
    private TvView tv;
    private TextView status;
    private String inputId;
    private String label;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        tv = new TvView(this);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(true);
        root.addView(tv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        status = new TextView(this);
        status.setTextColor(0xCCFFFFFF);
        status.setTextSize(22);
        status.setTypeface(getResources().getFont(R.font.outfit));
        status.setGravity(Gravity.CENTER);
        root.addView(status, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(root);
        readIntent();
        tv.setCallback(new TvView.TvInputCallback() {
            @Override
            public void onVideoAvailable(String id) {
                setKeepAwake(true);
                status.animate().cancel();
                status.animate().alpha(0f).setDuration(200).start();
            }

            @Override
            public void onVideoUnavailable(String id, int reason) {
                setKeepAwake(false);
                if (reason != TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING) {
                    status.setText(getString(R.string.no_signal, label));
                }
                status.animate().cancel();
                status.animate().alpha(1f).setDuration(300).start();
            }

            @Override
            public void onConnectionFailed(String id) {
                setKeepAwake(false);
                status.animate().cancel();
                status.setText(getString(R.string.input_failed, label));
                status.setAlpha(1f);
            }

            @Override
            public void onDisconnected(String id) {
                setKeepAwake(false);
                finish();
            }
        });
    }

    private void setKeepAwake(boolean awake) {
        if (awake) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (root != null) {
            root.setKeepScreenOn(awake);
        }
        if (tv != null) {
            tv.setKeepScreenOn(awake);
        }
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        setKeepAwake(false);
        readIntent();
        tune();
    }

    private void readIntent() {
        inputId = getIntent().getStringExtra(EXTRA_INPUT_ID);
        label = getIntent().getStringExtra(EXTRA_LABEL);
        if (label == null) label = "";
        status.animate().cancel();
        status.setText(label);
        status.setAlpha(1f);
    }

    @Override
    protected void onStart() {
        super.onStart();
        tune();
    }

    private void tune() {
        if (inputId == null) {
            setKeepAwake(false);
            finish();
            return;
        }
        tv.tune(inputId, TvContract.buildChannelUriForPassthroughInput(inputId));
        tv.requestFocus();
    }

    @Override
    protected void onStop() {
        super.onStop();
        setKeepAwake(false);
        tv.reset();   // release the input session; the hardware path goes back to the system
        finish();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Back leaves; it must not reach the TvView, whose input session swallows it.
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) finish();
            return true;
        }
        // Everything else (e.g. CEC-forwarded keys) goes to the input first.
        if (tv.dispatchKeyEvent(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        setKeepAwake(false);
        tv.setCallback(null);
        View v = tv;
        v.setVisibility(View.GONE);
    }
}
