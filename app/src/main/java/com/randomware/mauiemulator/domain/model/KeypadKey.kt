package com.randomware.mauiemulator.domain.model

/**
 * Hardware keypad buttons mapped to both QEMU QKeyCode names (for QMP input-send-event)
 * and X11 keysyms (for RFB/VNC KeyEvent messages) handled by the mt626x_kp peripheral.
 */
enum class KeypadKey(
    val label: String,
    val subLabel: String = "",
    val qKeyCode: String,
    val x11KeySym: Int,
    val mtkScanIndex: Int,
) {
    SOFT_LEFT("LSK", "Menu", "f1", 0xFFBE, 0),
    SOFT_RIGHT("RSK", "Back", "f2", 0xFFBF, 1),
    CALL("Call", "", "f3", 0xFFC0, 2),
    END_POWER("End", "Power", "f4", 0xFFC1, 3),
    DPAD_UP("▲", "", "up", 0xFF52, 4),
    DPAD_DOWN("▼", "", "down", 0xFF54, 5),
    DPAD_LEFT("◀", "", "left", 0xFF51, 6),
    DPAD_RIGHT("▶", "", "right", 0xFF53, 7),
    DPAD_CENTER("OK", "", "ret", 0xFF0D, 8),
    NUM_1("1", ".,?!", "1", 0x0031, 9),
    NUM_2("2", "ABC", "2", 0x0032, 10),
    NUM_3("3", "DEF", "3", 0x0033, 11),
    NUM_4("4", "GHI", "4", 0x0034, 12),
    NUM_5("5", "JKL", "5", 0x0035, 13),
    NUM_6("6", "MNO", "6", 0x0036, 14),
    NUM_7("7", "PQRS", "7", 0x0037, 15),
    NUM_8("8", "TUV", "8", 0x0038, 16),
    NUM_9("9", "WXYZ", "9", 0x0039, 17),
    STAR("*", "+", "kp_multiply", 0x002A, 18),
    NUM_0("0", "␣", "0", 0x0030, 19),
    POUND("#", "⇧", "f5", 0x0023, 20),
    VOL_UP("Vol+", "", "pgup", 0xFF55, 21),
    VOL_DOWN("Vol-", "", "pgdn", 0xFF56, 22),
    HOME("Home", "", "home", 0xFF50, 23),
}
