package com.psr.privacy;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewManager;
import android.view.Window;
import android.view.WindowManager;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * PSR privacy layer injected into the original app.
 *
 * - Forces FLAG_SECURE on every activity, dialog and window the app creates
 *   (blocks screenshots / screen recording and blanks the Recents thumbnail).
 * - Blind tap app lock: once the app leaves the foreground (or the process is
 *   started fresh) every activity is covered by a full-screen black window.
 *   The user taps the left/right half of the screen in a preset order and
 *   presses Back to confirm.
 */
public final class PrivacyGuard {

    static final String PREFS = "psr_privacy";
    private static final String K_SALT = "lock_salt";
    private static final String K_HASH = "lock_hash";
    private static final String K_HIDE_RECENTS = "hide_recents";

    public static final char LEFT = 'L';
    public static final char RIGHT = 'R';

    private static Application app;
    private static boolean installed;

    static boolean locked;
    private static int startedCount;
    private static final Set<Activity> liveActivities =
            Collections.newSetFromMap(new WeakHashMap<Activity, Boolean>());
    private static final Map<Activity, LockView> lockViews = new WeakHashMap<>();
    private static WeakReference<Activity> resumedActivity;

    /** Taps entered on the lock screen since the last confirmation. */
    private static final StringBuilder input = new StringBuilder();
    /** True after a failed confirmation: the next Back with no new taps exits. */
    private static boolean exitArmed;
    private static long lastBackAt;

    private PrivacyGuard() {
    }

    // ------------------------------------------------------------------ install

    /** Called from the Application's onCreate (injected). */
    public static void install(Application application) {
        if (installed) {
            return;
        }
        installed = true;
        app = application;
        locked = isLockEnabled(application);
        application.registerActivityLifecycleCallbacks(new Callbacks());
    }

    private static final class Callbacks implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityPreCreated(Activity activity, Bundle savedInstanceState) {
            secureActivity(activity);
        }

        @Override
        public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
            secureActivity(activity);
            liveActivities.add(activity);
            if (locked) {
                attachLock(activity);
            }
        }

        @Override
        public void onActivityStarted(Activity activity) {
            startedCount++;
            if (locked) {
                attachLock(activity);
            }
        }

        @Override
        public void onActivityResumed(Activity activity) {
            resumedActivity = new WeakReference<>(activity);
            applyRecentsVisibility(activity);
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
            if (startedCount > 0) {
                startedCount--;
            }
            if (startedCount == 0 && !activity.isChangingConfigurations()) {
                // The whole app just left the foreground (Home, Recents, another
                // app, screen off ...). Cover it right away so nothing is visible
                // when it comes back.
                lockNow();
            }
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
            liveActivities.remove(activity);
            detachLock(activity);
            if (resumedActivity != null && resumedActivity.get() == activity) {
                resumedActivity = null;
            }
        }
    }

    // ------------------------------------------------------------ secure windows

    static void secureActivity(Activity activity) {
        Window window = activity.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        if (Build.VERSION.SDK_INT >= 33) {
            activity.setRecentsScreenshotEnabled(false);
        }
    }

    private static void secureParams(ViewGroup.LayoutParams params) {
        if (params instanceof WindowManager.LayoutParams) {
            ((WindowManager.LayoutParams) params).flags |= WindowManager.LayoutParams.FLAG_SECURE;
        }
    }

    /** Replaces every ViewManager.addView call of the app (injected). */
    public static void addView(ViewManager manager, View view, ViewGroup.LayoutParams params) {
        secureParams(params);
        manager.addView(view, params);
    }

    /** Replaces every ViewManager.updateViewLayout call of the app (injected). */
    public static void updateViewLayout(ViewManager manager, View view, ViewGroup.LayoutParams params) {
        secureParams(params);
        manager.updateViewLayout(view, params);
    }

    /** Replaces every Dialog.show call of the app (injected). */
    public static void showDialog(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        dialog.show();
        if (locked) {
            // Keep the lock window above dialogs that pop up while locked.
            raiseLocks();
        }
    }

    // ------------------------------------------------------------------ lock UI

    private static void attachLock(Activity activity) {
        if (activity.isFinishing() || lockViews.get(activity) != null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) {
            return;
        }
        LockView view = new LockView(activity);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION,
                WindowManager.LayoutParams.FLAG_SECURE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE);
        lp.windowAnimations = 0;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        lp.setTitle("PSR");
        if (Build.VERSION.SDK_INT >= 30) {
            lp.setFitInsetsTypes(0);
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        try {
            activity.getWindowManager().addView(view, lp);
            lockViews.put(activity, view);
        } catch (RuntimeException ignored) {
            // Activity window token not usable any more; it is going away.
        }
    }

    private static void detachLock(Activity activity) {
        LockView view = lockViews.remove(activity);
        if (view == null) {
            return;
        }
        try {
            activity.getWindowManager().removeViewImmediate(view);
        } catch (RuntimeException ignored) {
        }
    }

    private static void raiseLocks() {
        for (Activity activity : new ArrayList<>(lockViews.keySet())) {
            detachLock(activity);
            attachLock(activity);
        }
    }

    static void lockNow() {
        if (!isLockEnabled(app)) {
            return;
        }
        locked = true;
        resetInput();
        for (Activity activity : new ArrayList<>(liveActivities)) {
            attachLock(activity);
        }
    }

    private static void unlock() {
        locked = false;
        resetInput();
        for (Activity activity : new ArrayList<>(lockViews.keySet())) {
            detachLock(activity);
        }
    }

    private static void resetInput() {
        input.setLength(0);
        exitArmed = false;
    }

    static void onTap(boolean left) {
        input.append(left ? LEFT : RIGHT);
        for (LockView view : lockViews.values()) {
            view.hideHint();
        }
    }

    static void onBack(LockView source) {
        long now = SystemClock.uptimeMillis();
        if (now - lastBackAt < 150) {
            return; // same press delivered twice (key event + back callback)
        }
        lastBackAt = now;
        if (!locked) {
            return;
        }
        if (input.length() > 0 && matches(app, input)) {
            unlock();
            return;
        }
        if (input.length() == 0 && exitArmed) {
            resetInput();
            source.activity.finishAffinity();
            return;
        }
        input.setLength(0);
        exitArmed = true;
        String hint = tr("再按一次退出", "Press again to exit");
        for (LockView view : lockViews.values()) {
            view.showHint(hint);
        }
    }

    // ---------------------------------------------------------------- settings

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isLockEnabled(Context context) {
        SharedPreferences p = prefs(context);
        return p.getString(K_HASH, null) != null && p.getString(K_SALT, null) != null;
    }

    static void setPasscode(Context context, CharSequence sequence) {
        byte[] saltBytes = new byte[16];
        new SecureRandom().nextBytes(saltBytes);
        String salt = hex(saltBytes);
        prefs(context).edit()
                .putString(K_SALT, salt)
                .putString(K_HASH, hash(salt, sequence))
                .apply();
        // Turning the lock on from inside the app must not lock the current session.
        locked = false;
    }

    static void disableLock(Context context) {
        prefs(context).edit().remove(K_SALT).remove(K_HASH).apply();
        unlock();
    }

    static boolean matches(Context context, CharSequence sequence) {
        SharedPreferences p = prefs(context);
        String salt = p.getString(K_SALT, null);
        String expected = p.getString(K_HASH, null);
        if (salt == null || expected == null) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                hash(salt, sequence).getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(String salt, CharSequence sequence) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) ':');
            digest.update(sequence.toString().getBytes(StandardCharsets.UTF_8));
            return hex(digest.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    static boolean isHiddenFromRecents(Context context) {
        return prefs(context).getBoolean(K_HIDE_RECENTS, false);
    }

    static void setHiddenFromRecents(Activity activity, boolean hidden) {
        prefs(activity).edit().putBoolean(K_HIDE_RECENTS, hidden).apply();
        applyRecentsVisibility(activity);
    }

    private static void applyRecentsVisibility(Activity activity) {
        try {
            ActivityManager am = (ActivityManager) activity.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return;
            }
            boolean hidden = isHiddenFromRecents(activity);
            List<ActivityManager.AppTask> tasks = am.getAppTasks();
            for (ActivityManager.AppTask task : tasks) {
                task.setExcludeFromRecents(hidden);
            }
        } catch (RuntimeException ignored) {
        }
    }

    /** Opens the app lock settings screen (called from the injected settings row). */
    public static void openSettings() {
        Activity top = resumedActivity != null ? resumedActivity.get() : null;
        Context context = top != null ? top : app;
        if (context == null) {
            return;
        }
        Intent intent = new Intent(context, LockSettingsActivity.class);
        if (top == null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    // ------------------------------------------------------------------- i18n

    private static Method appLanguagePicker;
    private static boolean appLanguageLookupDone;

    /** Picks the Chinese or English text following the app's own language setting. */
    public static String tr(String zh, String en) {
        if (!appLanguageLookupDone) {
            appLanguageLookupDone = true;
            try {
                // Obfuscated helper of the original app: pk1.a(zh, en).
                appLanguagePicker = Class.forName("pk1").getMethod("a", String.class, String.class);
            } catch (Throwable ignored) {
                appLanguagePicker = null;
            }
        }
        if (appLanguagePicker != null) {
            try {
                Object result = appLanguagePicker.invoke(null, zh, en);
                if (result instanceof String) {
                    return (String) result;
                }
            } catch (Throwable ignored) {
            }
        }
        return Locale.getDefault().getLanguage().startsWith("zh") ? zh : en;
    }
}
