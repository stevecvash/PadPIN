package io.github.padpin;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Reads Android's key layout file (.kl) for an input device, the same file Android uses, so a
 * raw Linux button code means the same thing to the helper as it does to apps.
 * Lookup order follows Android: Vendor_Product_Version, Vendor_Product, device name, Generic.
 */
final class KeyLayout {

    private static final String[] ROOTS = {
            "/product/usr/keylayout/", "/system_ext/usr/keylayout/", "/odm/usr/keylayout/",
            "/vendor/usr/keylayout/", "/system/usr/keylayout/", "/data/system/devices/keylayout/"
    };

    /** Raw key code -> Android key name without "KEYCODE_" (e.g. 304 -> "BUTTON_A"). */
    final Map<Integer, String> keys = new HashMap<>();
    /** Raw axis code -> Android axis name (e.g. 0x0a -> "BRAKE"). */
    final Map<Integer, String> axes = new HashMap<>();
    /** File used, or "" if none was found. */
    final String file;

    private KeyLayout(String file) {
        this.file = file;
    }

    static KeyLayout forDevice(int vendor, int product, int version, String name) {
        String[] candidates = new String[4];
        int n = 0;
        if (vendor != 0 || product != 0) {
            if (version != 0) {
                candidates[n++] = String.format(Locale.US, "Vendor_%04x_Product_%04x_Version_%04x.kl",
                        vendor, product, version);
            }
            candidates[n++] = String.format(Locale.US, "Vendor_%04x_Product_%04x.kl", vendor, product);
        }
        if (name != null && !name.isEmpty()) candidates[n++] = name.replaceAll("[^A-Za-z0-9_-]", "_") + ".kl";
        candidates[n++] = "Generic.kl";
        for (int i = 0; i < n; i++) {
            for (String root : ROOTS) {
                File f = new File(root + candidates[i]);
                if (f.canRead()) {
                    KeyLayout kl = new KeyLayout(f.getPath());
                    if (kl.parse(f)) return kl;
                }
            }
        }
        return new KeyLayout("");
    }

    private boolean parse(File f) {
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int hash = line.indexOf('#');
                if (hash >= 0) line = line.substring(0, hash);
                String[] t = line.trim().split("\\s+");
                if (t.length < 3) continue;
                if ("key".equals(t[0]) && !"usage".equals(t[1])) {
                    Integer code = parseCode(t[1]);
                    if (code != null) keys.put(code, t[2]);
                } else if ("axis".equals(t[0])) {
                    Integer code = parseCode(t[1]);
                    // Plain "axis <code> <NAME>" only; split/invert forms aren't needed here.
                    if (code != null && !"split".equals(t[2]) && !"invert".equals(t[2])) axes.put(code, t[2]);
                }
            }
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static Integer parseCode(String s) {
        try {
            return s.startsWith("0x") || s.startsWith("0X")
                    ? Integer.parseInt(s.substring(2), 16) : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
