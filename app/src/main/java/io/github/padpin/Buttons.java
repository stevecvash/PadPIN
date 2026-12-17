package io.github.padpin;

import java.util.Locale;

/**
 * Converts controller input into physical button names, independent of the Retroid
 * Xbox/Retro layout setting. Shared by the app (Android KeyEvents) and the helper
 * (raw Linux input events).
 *
 * Measured on Retroid Pocket Duo firmware 1.0.0.157:
 *   Retro layout: device "Retroid Pocket Controller", face buttons report their printed letter.
 *   Xbox layout:  device "Xbox Wireless Controller", A<->B and X<->Y are swapped.
 */
final class Buttons {

    private Buttons() {}

    static final String START = "START";
    static final String SELECT = "SELECT";

    /** Buttons that can be assigned a digit. START submits, SELECT clears. */
    static final String[] MAPPABLE = {
            "UP", "DOWN", "LEFT", "RIGHT", "A", "B", "X", "Y",
            "L1", "R1", "L2", "R2", "L3", "R3"
    };

    static String label(String b) {
        switch (b) {
            case "UP": return "D-pad Up";
            case "DOWN": return "D-pad Down";
            case "LEFT": return "D-pad Left";
            case "RIGHT": return "D-pad Right";
            case "L3": return "L3 (left stick click)";
            case "R3": return "R3 (right stick click)";
            default: return b;
        }
    }

    static boolean isXbox(String deviceName) {
        return deviceName != null && deviceName.toLowerCase(Locale.US).contains("xbox");
    }

    /** Raw Linux key code (from /dev/input) to physical button. */
    static String fromEvdevKey(int code, boolean xbox) {
        switch (code) {
            case 304: return xbox ? "B" : "A";   // BTN_SOUTH
            case 305: return xbox ? "A" : "B";   // BTN_EAST
            case 307: return xbox ? "Y" : "X";   // BTN_NORTH
            case 308: return xbox ? "X" : "Y";   // BTN_WEST
            case 310: return "L1";
            case 311: return "R1";
            case 312: return "L2";
            case 313: return "R2";
            case 314: return SELECT;
            case 315: return START;
            case 317: return "L3";
            case 318: return "R3";
            case 544: return "UP";               // BTN_DPAD_* (not used on the Duo, kept for other devices)
            case 545: return "DOWN";
            case 546: return "LEFT";
            case 547: return "RIGHT";
            default: return null;
        }
    }

    /** Android KeyEvent code to physical button. */
    static String fromAndroidKey(int keyCode, boolean xbox) {
        switch (keyCode) {
            case 96: return xbox ? "B" : "A";    // BUTTON_A
            case 97: return xbox ? "A" : "B";    // BUTTON_B
            case 99: return xbox ? "Y" : "X";    // BUTTON_X
            case 100: return xbox ? "X" : "Y";   // BUTTON_Y
            case 102: return "L1";
            case 103: return "R1";
            case 104: return "L2";
            case 105: return "R2";
            case 106: return "L3";
            case 107: return "R3";
            case 108: return START;
            case 109: return SELECT;
            case 19: return "UP";                // DPAD_* (if a device reports keys instead of a hat)
            case 20: return "DOWN";
            case 21: return "LEFT";
            case 22: return "RIGHT";
            default: return null;
        }
    }
}
