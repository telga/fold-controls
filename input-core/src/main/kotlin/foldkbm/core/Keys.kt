package foldkbm.core

/**
 * The only names a profile may bind (the action allowlist). Values are Linux evdev codes, which is what
 * the uinput backend speaks; names follow Android's KeyEvent constants so profiles read like Android.
 */
object Keys {
    const val MOUSE_LEFT = 272
    const val MOUSE_RIGHT = 273
    const val MOUSE_MIDDLE = 274

    val byName: Map<String, Int> = buildMap {
        "QWERTYUIOP".forEachIndexed { i, c -> put("KEYCODE_$c", 16 + i) }
        "ASDFGHJKL".forEachIndexed { i, c -> put("KEYCODE_$c", 30 + i) }
        "ZXCVBNM".forEachIndexed { i, c -> put("KEYCODE_$c", 44 + i) }
        (1..9).forEach { put("KEYCODE_$it", it + 1) }
        put("KEYCODE_0", 11)
        (1..10).forEach { put("KEYCODE_F$it", 58 + it) }
        put("KEYCODE_F11", 87); put("KEYCODE_F12", 88)
        put("KEYCODE_ESCAPE", 1); put("KEYCODE_MINUS", 12); put("KEYCODE_EQUALS", 13)
        put("KEYCODE_DEL", 14); put("KEYCODE_TAB", 15); put("KEYCODE_LEFT_BRACKET", 26)
        put("KEYCODE_RIGHT_BRACKET", 27); put("KEYCODE_ENTER", 28); put("KEYCODE_CTRL_LEFT", 29)
        put("KEYCODE_SEMICOLON", 39); put("KEYCODE_APOSTROPHE", 40); put("KEYCODE_GRAVE", 41)
        put("KEYCODE_SHIFT_LEFT", 42); put("KEYCODE_BACKSLASH", 43); put("KEYCODE_COMMA", 51)
        put("KEYCODE_PERIOD", 52); put("KEYCODE_SLASH", 53); put("KEYCODE_SHIFT_RIGHT", 54)
        put("KEYCODE_ALT_LEFT", 56); put("KEYCODE_SPACE", 57); put("KEYCODE_CAPS_LOCK", 58)
        put("KEYCODE_CTRL_RIGHT", 97); put("KEYCODE_ALT_RIGHT", 100); put("KEYCODE_MOVE_HOME", 102)
        put("KEYCODE_DPAD_UP", 103); put("KEYCODE_PAGE_UP", 104); put("KEYCODE_DPAD_LEFT", 105)
        put("KEYCODE_DPAD_RIGHT", 106); put("KEYCODE_MOVE_END", 107); put("KEYCODE_DPAD_DOWN", 108)
        put("KEYCODE_PAGE_DOWN", 109); put("KEYCODE_INSERT", 110); put("KEYCODE_FORWARD_DEL", 111)
        put("KEYCODE_META_LEFT", 125)
        put("MOUSE_LEFT", MOUSE_LEFT); put("MOUSE_RIGHT", MOUSE_RIGHT); put("MOUSE_MIDDLE", MOUSE_MIDDLE)
    }

    val modifiers: Set<Int> = setOf(29, 97, 42, 54, 56, 100, 125)
    val mouseButtons: Set<Int> = setOf(MOUSE_LEFT, MOUSE_RIGHT, MOUSE_MIDDLE)

    fun code(name: String): Int = byName[name] ?: throw ProfileError("unknown key '$name'")
}
