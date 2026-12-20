package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityOptions;
import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowManager;

/**
 * Local Fire OS adapter: bring our existing task forward, or use an alarm for
 * first launch. A non-interactive accessibility overlay hides Amazon's home.
 * Based on the approach in humblemuzzu/dumbtv Guard.java (MIT); see DUMBTV-LICENSE.txt.
 * Requires alarm_manager_constants min_futurity=0 on this Fire OS 7 device.
 * Does not intercept media, read screen contents, disable Amazon Home or run a poller.
 */
final class FireHomeRedirect {
    private static FireHomeRedirect active;
    private static long lastHomeFocus;
    private final AccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WindowManager windows;
    private final AlarmManager alarms;
    private final PendingIntent target;
    private View cover;
    private long lastRequest;
    private boolean waitingForDraw;
    private final Runnable timeout = this::hide;
    private final Runnable dispatch = this::launch;

    FireHomeRedirect(AccessibilityService service) {
        this.service = service;
        windows = service.getSystemService(WindowManager.class);
        alarms = service.getSystemService(AlarmManager.class);
        Intent home = new Intent(service, MainActivity.class)
                .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        target = PendingIntent.getActivity(service, 7421, home,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE,
                ActivityOptions.makeCustomAnimation(service, 0, 0).toBundle());
        addCover();
        active = this;
    }

    /** Adds the cover; false while the window token is not valid yet (right after a reinstall's reconnect). */
    private boolean addCover() {
        if (cover != null) return true;
        View view = new View(service);
        view.setBackgroundColor(Color.BLACK);
        view.setVisibility(View.GONE);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        params.windowAnimations = 0;
        try {
            windows.addView(view, params);
        } catch (RuntimeException refused) { // BadTokenException, or the window manager gone
            android.util.Log.w("FireHomeRedirect", "cover unavailable, redirecting without it", refused);
            return false;
        }
        cover = view;
        return true;
    }

    void request() {
        long now = SystemClock.uptimeMillis();
        if (now - lastRequest < 600) return;
        lastRequest = now;
        android.util.Log.i("FireHomeRedirect", "cover requested");
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, 4000); // Fail open, allowing for this 1 GB stick under load.
        if (!addCover()) {
            launch();
            return;
        }
        if (cover.getVisibility() == View.VISIBLE) {
            launch();
            return;
        }
        waitingForDraw = true;
        cover.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                if (cover != null && cover.getViewTreeObserver().isAlive()) {
                    cover.getViewTreeObserver().removeOnPreDrawListener(this);
                }
                if (waitingForDraw) launch();
                return true;
            }
        });
        cover.setVisibility(View.VISIBLE);
        handler.postDelayed(dispatch, 120); // Also handle a missing first-draw callback.
    }

    private void launch() {
        waitingForDraw = false;
        handler.removeCallbacks(dispatch);
        // Reusing our own live task avoids an activity launch entirely and is faster
        // on this Fire OS 7 build than the alarm path (also used by dumbtv's Keeper).
        ActivityManager manager = service.getSystemService(ActivityManager.class);
        try {
            for (ActivityManager.AppTask task : manager.getAppTasks()) {
                ActivityManager.RecentTaskInfo info = task.getTaskInfo();
                if (info.baseActivity != null && info.topActivity != null
                        && MainActivity.class.getName().equals(info.baseActivity.getClassName())
                        && MainActivity.class.getName().equals(info.topActivity.getClassName())) {
                    task.moveToFront();
                    android.util.Log.i("FireHomeRedirect", "moved existing home task");
                    return;
                }
            }
        } catch (SecurityException | IllegalArgumentException unavailable) {
            android.util.Log.w("FireHomeRedirect", "task move unavailable", unavailable);
        }
        android.util.Log.i("FireHomeRedirect", "dispatch alarm");
        alarms.setExact(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime(), target);
    }

    private void hide() {
        waitingForDraw = false;
        handler.removeCallbacks(dispatch);
        handler.removeCallbacks(timeout);
        alarms.cancel(target);
        if (cover != null) cover.setVisibility(View.GONE);
    }

    /** A stock home event from before Home's last focus, with Home still in front: this redirect already won. */
    static boolean wasShownAfter(long eventTime) {
        return staleStockHome(eventTime, lastHomeFocus, MainActivity.inFront);
    }

    /** Only while Home is still in front: Home focused after the event and then lost to Amazon's home is no reason
     *  to stay put, and the focus time alone let a stock home that came up over it at sleep go unredirected. */
    static boolean staleStockHome(long eventTime, long lastHomeFocus, boolean homeInFront) {
        return homeInFront && eventTime <= lastHomeFocus;
    }

    /** The last activity window the helper saw: none yet, Amazon's home, this launcher's Home, or anything else. */
    static final int FRONT_UNKNOWN = 0, FRONT_STOCK_HOME = 1, FRONT_OWN_HOME = 2, FRONT_OTHER = 3;

    static int front(int previous, boolean stockHome, boolean ownHome, boolean activity) {
        if (stockHome) return FRONT_STOCK_HOME;
        if (ownHome) return FRONT_OWN_HOME;
        return activity ? FRONT_OTHER : previous; // panels, toasts and overlays leave the screen under them in front
    }

    /** After the screen goes off: Fire OS starts its home 1 to 40 s later, often with no window event, as it never
     *  draws with the screen off. Bounded: four looks, the last 90 s after screen-off. */
    static final long[] SCREEN_OFF_CHECKS_MS = {3_000L, 15_000L, 45_000L, 90_000L};

    /** Screen off or on: back to Home when Amazon's home was the last window, or when Home was and is no longer in
     *  front with no other window since, which at sleep is Fire OS starting its home without a window event. */
    static boolean redirectOnPowerChange(int front, boolean homeInFront) {
        return !homeInFront && (front == FRONT_STOCK_HOME || front == FRONT_OWN_HOME);
    }

    static void shown() {
        lastHomeFocus = SystemClock.uptimeMillis();
        if (active != null) {
            android.util.Log.i("FireHomeRedirect", "home focused");
            active.hide();
        }
    }

    /** Do not pull the user back if another app or a settings window opened meanwhile. */
    void cancel() {
        hide();
    }

    void destroy() {
        hide();
        if (cover != null) {
            try {
                windows.removeView(cover);
            } catch (RuntimeException alreadyGone) {
                // the service's window token went first
            }
            cover = null;
        }
        if (active == this) active = null;
    }
}
