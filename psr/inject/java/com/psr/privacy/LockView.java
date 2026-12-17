package com.psr.privacy;

import android.app.Activity;
import android.graphics.Color;
import android.os.Build;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

/**
 * Root view of the black lock window. Shows nothing while the user taps; the
 * only text it can show is the "press again to exit" hint after a wrong code.
 */
final class LockView extends FrameLayout {

    final Activity activity;
    private final TextView hint;
    private Object backCallback;
    private Object backDispatcher; // OnBackInvokedDispatcher on API 33+

    private final Runnable hideHintRunnable = new Runnable() {
        @Override
        public void run() {
            hideHint();
        }
    };

    LockView(Activity activity) {
        super(activity);
        this.activity = activity;
        setBackgroundColor(Color.BLACK);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        hint = new TextView(activity);
        hint.setTextColor(0xFF8C8C8C);
        hint.setTextSize(15f);
        hint.setGravity(Gravity.CENTER);
        hint.setVisibility(View.GONE);
        addView(hint, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = event.getX(event.getActionIndex());
            PrivacyGuard.onTap(x < getWidth() / 2f);
        }
        return true;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        return true;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                PrivacyGuard.onBack(this);
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_VOLUME_UP
                || code == KeyEvent.KEYCODE_VOLUME_DOWN
                || code == KeyEvent.KEYCODE_VOLUME_MUTE) {
            return false; // let the system change the volume
        }
        return true; // swallow every other key while locked
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        requestFocus();
        if (Build.VERSION.SDK_INT >= 33) {
            registerBackCallback();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(hideHintRunnable);
        if (Build.VERSION.SDK_INT >= 33) {
            unregisterBackCallback();
        }
        super.onDetachedFromWindow();
    }

    private void registerBackCallback() {
        OnBackInvokedDispatcher dispatcher = findOnBackInvokedDispatcher();
        if (dispatcher == null) {
            return;
        }
        OnBackInvokedCallback callback = new OnBackInvokedCallback() {
            @Override
            public void onBackInvoked() {
                PrivacyGuard.onBack(LockView.this);
            }
        };
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback);
        backDispatcher = dispatcher;
        backCallback = callback;
    }

    private void unregisterBackCallback() {
        if (backDispatcher != null && backCallback != null) {
            try {
                ((OnBackInvokedDispatcher) backDispatcher)
                        .unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback);
            } catch (RuntimeException ignored) {
            }
        }
        backDispatcher = null;
        backCallback = null;
    }

    void showHint(String text) {
        hint.setText(text);
        hint.setVisibility(View.VISIBLE);
        removeCallbacks(hideHintRunnable);
        postDelayed(hideHintRunnable, 2500);
    }

    void hideHint() {
        removeCallbacks(hideHintRunnable);
        hint.setVisibility(View.GONE);
    }
}
