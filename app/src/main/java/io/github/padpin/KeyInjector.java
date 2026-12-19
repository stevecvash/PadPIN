package io.github.padpin;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import java.lang.reflect.Method;

/**
 * Sends key presses into Android, used by the helper (which runs as the shell user, so it
 * may inject input). The fast path calls the input manager directly, taking about a
 * millisecond per key; if that isn't available it falls back to the slower `input` command.
 */
final class KeyInjector {

    private KeyInjector() {}

    /** The display that shows the lock screen. Keys always go here, whichever screen has focus. */
    static final int MAIN_DISPLAY = 0;

    interface Fallback {
        void run(int[] keyCodes);
    }

    private static Object manager;
    private static Method inject;
    private static boolean tried;
    private static boolean fast;
    private static Method setDisplayId;   // hidden InputEvent.setDisplayId(int), may be unavailable

    /** Whether keys can be aimed at the main display (needed on multi-screen devices). */
    static synchronized boolean canTargetDisplay() {
        return setDisplayId != null;
    }

    /** Returns null if the fast path works, otherwise why it doesn't. */
    static synchronized String init() {
        if (tried) return fast ? null : "unavailable";
        tried = true;
        try {
            Object im;
            try {
                Class<?> g = Class.forName("android.hardware.input.InputManagerGlobal"); // Android 14+
                im = g.getDeclaredMethod("getInstance").invoke(null);
            } catch (ClassNotFoundException e) {
                Class<?> c = Class.forName("android.hardware.input.InputManager");
                Method gi = c.getDeclaredMethod("getInstance");
                gi.setAccessible(true);
                im = gi.invoke(null);
            }
            Method m = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            m.setAccessible(true);
            manager = im;
            inject = m;
            try {
                setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
            } catch (Throwable ignored) {
                setDisplayId = null;
            }
            fast = true;
            return null;
        } catch (Throwable t) {
            fast = false;
            return t.toString();
        }
    }

    /** Presses each key (down + up) in order. */
    static void press(Fallback fallback, int... keyCodes) {
        // Only use the fast path if keys can be aimed at the main display; otherwise they could
        // reach whatever another screen is showing. The input command can always aim them.
        if (init() == null && canTargetDisplay()) {
            try {
                for (int code : keyCodes) {
                    long now = SystemClock.uptimeMillis();
                    send(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0,
                            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
                    send(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, 0,
                            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
                }
                return;
            } catch (Throwable t) {
                synchronized (KeyInjector.class) {
                    fast = false;
                }
            }
        }
        fallback.run(keyCodes);
    }

    private static void send(KeyEvent e) throws Exception {
        if (setDisplayId != null) setDisplayId.invoke(e, MAIN_DISPLAY);
        Object ok = inject.invoke(manager, e, 0); // 0 = asynchronous; order is preserved
        if (ok instanceof Boolean && !((Boolean) ok)) throw new IllegalStateException("injection refused");
    }

    static int digit(char c) {
        return KeyEvent.KEYCODE_0 + (c - '0');
    }
}
