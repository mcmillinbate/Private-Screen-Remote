package com.psr.privacy;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** App lock settings: enable / change / disable the blind tap code. */
public final class LockSettingsActivity extends Activity {

    private static final int BG = 0xFF101010;
    private static final int CARD = 0xFF1E1E1E;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int TEXT_2 = 0xFFAAAAAA;

    private static final int MODE_OVERVIEW = 0;
    private static final int MODE_ENTER = 1;
    private static final int MODE_CONFIRM = 2;

    private int mode = MODE_OVERVIEW;
    private final StringBuilder entry = new StringBuilder();
    private String firstEntry;

    private LinearLayout root;
    private TextView sequenceView;
    private TextView primaryButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        if (Build.VERSION.SDK_INT < 35) {
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
        }
        window.getDecorView().setBackgroundColor(BG);
        setTitle(PrivacyGuard.tr("应用锁", "App lock"));

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        final int pad = dp(20);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                v.setPadding(pad + insets.getSystemWindowInsetLeft(),
                        pad + insets.getSystemWindowInsetTop(),
                        pad + insets.getSystemWindowInsetRight(),
                        pad + insets.getSystemWindowInsetBottom());
                return insets;
            }
        });
        root.setPadding(pad, pad, pad, pad);
        setContentView(root);
        showOverview();
    }

    private Object entryBackCallback; // OnBackInvokedCallback on API 33+

    /** On API 33+ (the app opts in to predictive back) onBackPressed is not called. */
    private void updateBackHandling() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        android.window.OnBackInvokedDispatcher dispatcher = getOnBackInvokedDispatcher();
        if (mode != MODE_OVERVIEW && entryBackCallback == null) {
            android.window.OnBackInvokedCallback cb = new android.window.OnBackInvokedCallback() {
                @Override
                public void onBackInvoked() {
                    showOverview();
                }
            };
            dispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb);
            entryBackCallback = cb;
        } else if (mode == MODE_OVERVIEW && entryBackCallback != null) {
            dispatcher.unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) entryBackCallback);
            entryBackCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (mode != MODE_OVERVIEW) {
            showOverview();
            return;
        }
        super.onBackPressed();
    }

    // ---------------------------------------------------------------- overview

    private void showOverview() {
        mode = MODE_OVERVIEW;
        entry.setLength(0);
        firstEntry = null;
        root.removeAllViews();
        root.requestApplyInsets();
        updateBackHandling();

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        col.addView(title(PrivacyGuard.tr("应用锁", "App lock")));

        boolean enabled = PrivacyGuard.isLockEnabled(this);
        TextView status = text(enabled
                ? PrivacyGuard.tr("状态：已开启", "Status: on")
                : PrivacyGuard.tr("状态：未开启", "Status: off"), 16, enabled ? TEXT : TEXT_2);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(status, margins(0, dp(4), 0, dp(12)));

        TextView how = text(PrivacyGuard.tr(
                "开启后，退出 PSR 或切到后台都会自动锁定。再次打开时为全屏黑屏，不显示任何内容。\n\n"
                        + "解锁方法：\n"
                        + "• 在屏幕左半边或右半边，按顺序盲点出口令（点击不会有任何显示）\n"
                        + "• 按返回键确认\n\n"
                        + "口令正确会直接进入；口令错误会提示「再按一次退出」并清空输入，此时再按一次返回键将退出应用。",
                "When on, PSR locks itself as soon as you leave it or it goes to the background. "
                        + "When you open it again the screen is completely black.\n\n"
                        + "To unlock:\n"
                        + "• Blindly tap the left or right half of the screen in your preset order (taps show nothing)\n"
                        + "• Press Back to confirm\n\n"
                        + "A correct code opens the app. A wrong code shows \"Press again to exit\" and clears the input; "
                        + "pressing Back again then exits."), 14, TEXT_2);
        how.setLineSpacing(0, 1.25f);
        col.addView(card(how), margins(0, 0, 0, dp(16)));

        if (enabled) {
            col.addView(button(PrivacyGuard.tr("修改口令", "Change code"), true, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showEntry(MODE_ENTER);
                }
            }), margins(0, 0, 0, dp(10)));
            col.addView(button(PrivacyGuard.tr("关闭应用锁", "Turn off app lock"), false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    PrivacyGuard.disableLock(LockSettingsActivity.this);
                    toast(PrivacyGuard.tr("应用锁已关闭", "App lock turned off"));
                    showOverview();
                }
            }), margins(0, 0, 0, dp(16)));
        } else {
            col.addView(button(PrivacyGuard.tr("设置口令并开启", "Set code and turn on"), true, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showEntry(MODE_ENTER);
                }
            }), margins(0, 0, 0, dp(16)));
        }

        // Hide from Recents
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.addView(text(PrivacyGuard.tr("从最近任务中隐藏", "Hide from Recents"), 16, TEXT));
        labels.addView(text(PrivacyGuard.tr(
                "开启后，离开 PSR 时它不会出现在最近任务列表中（界面预览始终被隐藏）。",
                "PSR will not appear in the Recents list after you leave it (its preview is always hidden)."),
                13, TEXT_2), margins(0, dp(2), dp(12), 0));
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        final Switch hide = new Switch(this);
        hide.setChecked(PrivacyGuard.isHiddenFromRecents(this));
        hide.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                PrivacyGuard.setHiddenFromRecents(LockSettingsActivity.this, checked);
            }
        });
        row.addView(hide);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hide.toggle();
            }
        });
        col.addView(card(row));
    }

    // ------------------------------------------------------------- code entry

    private void showEntry(int newMode) {
        mode = newMode;
        entry.setLength(0);
        if (newMode == MODE_ENTER) {
            firstEntry = null;
        }
        root.removeAllViews();
        root.requestApplyInsets();
        updateBackHandling();

        root.addView(title(newMode == MODE_ENTER
                ? PrivacyGuard.tr("设置口令", "Set code")
                : PrivacyGuard.tr("再次输入口令", "Enter the code again")));
        root.addView(text(newMode == MODE_ENTER
                        ? PrivacyGuard.tr("点击下方区域的左半边或右半边，按顺序输入口令，长度不限。",
                        "Tap the left or right half of the area below in order. Any length.")
                        : PrivacyGuard.tr("再输入一遍同样的顺序以确认。", "Repeat the same order to confirm."),
                14, TEXT_2), margins(0, dp(4), 0, dp(12)));

        sequenceView = text("", 20, TEXT);
        sequenceView.setTypeface(Typeface.DEFAULT_BOLD);
        sequenceView.setMinLines(2);
        root.addView(card(sequenceView), margins(0, 0, 0, dp(12)));

        PadView pad = new PadView(this);
        root.addView(pad, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.addView(button(PrivacyGuard.tr("撤销", "Undo"), false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (entry.length() > 0) {
                    entry.setLength(entry.length() - 1);
                }
                refreshEntry();
            }
        }), weighted(0, dp(8)));
        buttons.addView(button(PrivacyGuard.tr("清空", "Clear"), false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                entry.setLength(0);
                refreshEntry();
            }
        }), weighted(dp(4), dp(4)));
        primaryButton = button(newMode == MODE_ENTER
                ? PrivacyGuard.tr("下一步", "Next")
                : PrivacyGuard.tr("完成", "Done"), true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onPrimary();
            }
        });
        buttons.addView(primaryButton, weighted(dp(8), 0));
        root.addView(buttons, margins(0, dp(12), 0, 0));
        root.addView(button(PrivacyGuard.tr("取消", "Cancel"), false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showOverview();
            }
        }), margins(0, dp(8), 0, 0));
        refreshEntry();
    }

    private void onPrimary() {
        if (entry.length() == 0) {
            return;
        }
        if (mode == MODE_ENTER) {
            firstEntry = entry.toString();
            showEntry(MODE_CONFIRM);
            return;
        }
        if (entry.toString().equals(firstEntry)) {
            PrivacyGuard.setPasscode(this, firstEntry);
            toast(PrivacyGuard.tr("应用锁已开启", "App lock is on"));
            showOverview();
        } else {
            toast(PrivacyGuard.tr("两次输入不一致，请重新设置", "The codes did not match. Try again."));
            showEntry(MODE_ENTER);
        }
    }

    private void refreshEntry() {
        if (sequenceView == null) {
            return;
        }
        if (entry.length() == 0) {
            sequenceView.setText(PrivacyGuard.tr("（尚未输入）", "(nothing yet)"));
            sequenceView.setTextColor(TEXT_2);
        } else {
            String left = PrivacyGuard.tr("左", "L");
            String right = PrivacyGuard.tr("右", "R");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < entry.length(); i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(entry.charAt(i) == PrivacyGuard.LEFT ? left : right);
            }
            sb.append("\n").append(PrivacyGuard.tr("共 " + entry.length() + " 位", entry.length() + " taps"));
            sequenceView.setText(sb);
            sequenceView.setTextColor(TEXT);
        }
        if (primaryButton != null) {
            primaryButton.setEnabled(entry.length() > 0);
            primaryButton.setAlpha(entry.length() > 0 ? 1f : 0.4f);
        }
    }

    /** Two-halves tap pad used while setting the code. */
    private final class PadView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int flashSide; // 0 none, 1 left, 2 right
        private final Runnable clearFlash = new Runnable() {
            @Override
            public void run() {
                flashSide = 0;
                invalidate();
            }
        };

        PadView(Context context) {
            super(context);
            line.setColor(0xFF555555);
            line.setStrokeWidth(dp(1));
            label.setColor(0xFF777777);
            label.setTextSize(dp(22));
            label.setTextAlign(Paint.Align.CENTER);
            setBackground(rounded(CARD, 0));
            setClipToOutline(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (flashSide != 0) {
                fill.setColor(0xFF333333);
                float l = flashSide == 1 ? 0 : w / 2f;
                canvas.drawRect(l, 0, l + w / 2f, h, fill);
            }
            canvas.drawLine(w / 2f, dp(12), w / 2f, h - dp(12), line);
            float y = h / 2f - (label.descent() + label.ascent()) / 2f;
            canvas.drawText(PrivacyGuard.tr("左", "Left"), w / 4f, y, label);
            canvas.drawText(PrivacyGuard.tr("右", "Right"), w * 3f / 4f, y, label);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                boolean left = event.getX(event.getActionIndex()) < getWidth() / 2f;
                entry.append(left ? PrivacyGuard.LEFT : PrivacyGuard.RIGHT);
                flashSide = left ? 1 : 2;
                invalidate();
                removeCallbacks(clearFlash);
                postDelayed(clearFlash, 120);
                refreshEntry();
            }
            return true;
        }
    }

    // ----------------------------------------------------------------- helpers

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private TextView title(String s) {
        TextView t = text(s, 24, TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable rounded(int color, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(14));
        if (strokeColor != 0) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    private View card(View content) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD, 0));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.addView(content, new LinearLayout.LayoutParams(-1, -2));
        return c;
    }

    private TextView button(String s, boolean primary, View.OnClickListener listener) {
        TextView b = text(s, 16, primary ? Color.BLACK : TEXT);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setMinHeight(dp(48));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setBackground(rounded(primary ? Color.WHITE : CARD, primary ? 0 : 0xFF444444));
        b.setClickable(true);
        b.setOnClickListener(listener);
        return b;
    }

    private LinearLayout.LayoutParams margins(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private LinearLayout.LayoutParams weighted(int l, int r) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.setMargins(l, 0, r, 0);
        return lp;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
