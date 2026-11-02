package com.seth.rvgandroid

import android.content.Context
import android.view.inputmethod.InputMethodManager

/**
 * Thin Android adapter for the pure [ImeToggle]: IME lists come from
 * InputMethodManager, the secure store is [AndroidSecureSettings].
 *
 * 1.3.6: the "current IME" supplier is the IMM's own
 * `currentInputMethodInfo?.id` — the system's actual current IME, not
 * the raw DEFAULT_INPUT_METHOD string (see ImeToggle.kt: a write of an
 * unknown id leaves the raw string showing the written value while the
 * system rejects the switch, so a raw-string poll can report SWITCHED
 * falsely). Note: there is no `currentInputMethodId` on
 * InputMethodManager; `currentInputMethodInfo.id` is the API (34).
 * All id comparisons use the runtime-resolved id from
 * `inputMethodList`, never a hardcoded component string.
 */
object ImeToggleAndroid {
    fun create(ctx: Context): ImeToggle {
        val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        return ImeToggle(
            store = AndroidSecureSettings(ctx),
            enabledImes = { imm.enabledInputMethodList.map { it.id } },
            allImes = { imm.inputMethodList.map { it.id } },
            isGrantHeld = { AndroidSecureSettings.isGrantHeld(ctx) },
            currentIme = {
                try {
                    imm.currentInputMethodInfo?.id
                } catch (_: Exception) {
                    null
                }
            }
        )
    }

    fun state(ctx: Context): ImeState = create(ctx).state()

    /** Short display name for an active IME id. */
    fun shortName(id: String?): String = when {
        id == null -> "none"
        id.startsWith(ImeToggle.RVG_PACKAGE + "/") -> "RVG Keyboard"
        id.startsWith(ImeToggle.GBOARD_PACKAGE + "/") -> "Gboard"
        else -> id.substringAfterLast("/").ifEmpty { id }
    }
}
