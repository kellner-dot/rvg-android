package com.seth.rvgandroid

/**
 * Programmatic keyboard toggle (1.3.4): switch the current input method
 * between the RVG keyboard and Gboard without the Settings dance.
 *
 * Mechanism: the app holds WRITE_SECURE_SETTINGS from the one-time adb
 * grant (`adb shell pm grant com.seth.rvgandroid
 * android.permission.WRITE_SECURE_SETTINGS`, persists across reboots)
 * and writes Settings.Secure.ENABLED_INPUT_METHODS /
 * Settings.Secure.DEFAULT_INPUT_METHOD — the same grant-backed pattern
 * the 1.3.2 rebind manager uses for ENABLED_ACCESSIBILITY_SERVICES.
 * Without the grant every write fails and the toggle refuses with
 * REFUSED_NO_GRANT; the manual Settings path is the fallback.
 *
 * HARD RULES — the toggle must never leave the phone with no usable
 * keyboard:
 *  - The default is never written to an id outside the enabled set
 *    (enable first, verify enabled, then switch).
 *  - The enabled set is only ever appended to, never pruned — except
 *    for dead RVG-package entries (see the 1.3.6 note below), which the
 *    system can never match and are removed when the RVG id is written.
 *  - Switching AWAY from RVG refuses when no other keyboard exists
 *    (RVG stays active — the only keyboard there is).
 *
 * 1.3.6 — IME id is resolved at runtime, never hardcoded (diagnosis
 * `rvg-1.3.5-build/IME-VERIFY-2026-11-01.md`): 1.3.4/1.3.5 wrote the
 * FULL flattened id `com.seth.rvgandroid/com.seth.rvgandroid
 * .RvgInputMethodService` into ENABLED_INPUT_METHODS, but Android
 * computes this IME's id as the SHORT form
 * `com.seth.rvgandroid/.RvgInputMethodService`
 * (`InputMethodInfo.computeId` = `ComponentName.flattenToShortString()`),
 * so the system's method-map lookup missed on every readback and RVG
 * was silently dropped — the write persisted, the system never saw it.
 * The id used for every write and comparison now comes from
 * `imm.inputMethodList` (the system's own ids): the entry whose package
 * is `com.seth.rvgandroid`. No full-form id is written on any path.
 * The enable path also removes any stale RVG-package entry that is not
 * the resolved id (the dead full-form entry 1.3.5 left behind).
 *
 * The verify poll reads the system's ACTUAL current IME (via the
 * `currentIme` supplier, wired to `imm.currentInputMethodInfo?.id`),
 * not the raw DEFAULT_INPUT_METHOD string: writing an unknown id makes
 * the system reject the switch while the raw string still shows the
 * written value, so a raw-string poll can report SWITCHED falsely.
 * When no supplier is given, the raw string is the fallback (old
 * behaviour, kept for callers without an IMM).
 *
 * No android imports in this file: the whole flow is JVM-unit-testable
 * with fakes (see rvg-1.3.6-build/tests/). Production wiring lives in
 * ImeToggleAndroid.kt.
 */

/** Keys in Settings.Secure (see android.provider.Settings.Secure). */
object ImeSettingsKeys {
    const val ENABLED_INPUT_METHODS = "enabled_input_methods"
    const val DEFAULT_INPUT_METHOD = "default_input_method"
}

enum class ImeTarget { RVG, GBOARD }

data class ImeState(
    val current: String?,
    val enabled: List<String>,
    val grantHeld: Boolean,
    /** RVG's id as the system reports it (from inputMethodList), or null
     *  when the RVG IME is not installed. */
    val rvgId: String? = null
) {
    val rvgActive: Boolean get() = rvgId != null && current == rvgId
    val rvgEnabled: Boolean get() = rvgId != null && enabled.contains(rvgId)
    val gboardId: String?
        get() = enabled.firstOrNull { it.startsWith(ImeToggle.GBOARD_PACKAGE + "/") }
}

data class ImeSwitchResult(
    val outcome: String,
    val detail: String,
    val active: String?,
    val enabled: List<String>
)

class ImeToggle(
    private val store: SecureSettingsStore,
    private val enabledImes: () -> List<String>,
    private val allImes: () -> List<String>,
    private val isGrantHeld: () -> Boolean,
    /** The system's actual current IME id (production: IMM's
     *  currentInputMethodInfo?.id). Null = fall back to reading the raw
     *  DEFAULT_INPUT_METHOD string. */
    private val currentIme: (() -> String?)? = null,
    private val sleepMs: (Long) -> Unit = { Thread.sleep(it) },
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val RVG_PACKAGE = "com.seth.rvgandroid"
        const val GBOARD_PACKAGE = "com.google.android.inputmethod.latin"
        const val VERIFY_TIMEOUT_MS = 2_000L
        const val VERIFY_INTERVAL_MS = 100L

        /** Gboard's flattened id: enabled first, else any installed IME. */
        fun resolveGboard(enabled: List<String>, all: List<String>): String? =
            enabled.firstOrNull { it.startsWith(GBOARD_PACKAGE + "/") }
                ?: all.firstOrNull { it.startsWith(GBOARD_PACKAGE + "/") }

        /**
         * RVG's id as the system reports it: the inputMethodList entry
         * whose package is ours. By definition the system's form — the
         * short form `com.seth.rvgandroid/.RvgInputMethodService` on
         * this device, whatever form a future build's class name
         * produces. Null when the RVG IME is not installed.
         */
        fun resolveRvg(all: List<String>): String? =
            all.firstOrNull { it.startsWith(RVG_PACKAGE + "/") }
    }

    fun state(): ImeState {
        val cur = currentImeValue()
        val enabled = try {
            enabledImes()
        } catch (_: Exception) {
            emptyList()
        }
        val grant = try {
            isGrantHeld()
        } catch (_: Exception) {
            false
        }
        return ImeState(cur, enabled, grant, resolveRvg(safeAll()))
    }

    /** The system's actual current IME id when a supplier is wired,
     *  else the raw DEFAULT_INPUT_METHOD string. */
    private fun currentImeValue(): String? {
        val supplier = currentIme
        if (supplier != null) {
            try {
                return supplier()
            } catch (_: Exception) {
                // Fall through to the raw string.
            }
        }
        return try {
            store.get(ImeSettingsKeys.DEFAULT_INPUT_METHOD)
        } catch (_: Exception) {
            null
        }
    }

    fun switchTo(target: ImeTarget): ImeSwitchResult {
        if (target == ImeTarget.RVG) {
            val s = state()
            val rvg = s.rvgId
                ?: return result(
                    "REFUSED_NO_FALLBACK", "RVG keyboard is not installed", s
                )
            return switchToComponent(rvg)
        }
        return switchToGboard()
    }

    /** Flip to the other keyboard: RVG active → away from RVG, else → RVG. */
    fun toggle(): ImeSwitchResult {
        val s = state()
        return if (s.rvgActive) switchAwayFromRvg() else switchTo(ImeTarget.RVG)
    }

    /**
     * Teardown call: get off the RVG keyboard. Gboard first; if Gboard
     * is absent, the first other enabled IME; refuse when no other
     * keyboard exists (RVG stays active). No-op when RVG is not active.
     */
    fun switchAwayFromRvg(): ImeSwitchResult {
        val s = state()
        if (!s.rvgActive) {
            return result("ALREADY_ACTIVE", "RVG keyboard is not the active IME", s)
        }
        val gboard = resolveGboard(s.enabled, safeAll())
        if (gboard != null) return switchToComponent(gboard)
        val other = s.enabled.firstOrNull { it != s.rvgId }
        if (other != null) return switchToComponent(other)
        return result(
            "REFUSED_NO_FALLBACK",
            "no other keyboard enabled; RVG stays active", s
        )
    }

    private fun switchToGboard(): ImeSwitchResult {
        val s = state()
        if (!s.grantHeld) {
            return result(
                "REFUSED_NO_GRANT",
                "WRITE_SECURE_SETTINGS grant not held; use Settings", s
            )
        }
        val gboard = resolveGboard(s.enabled, safeAll())
            ?: return result("REFUSED_NO_FALLBACK", "Gboard is not installed", s)
        return switchToComponent(gboard)
    }

    private fun switchToComponent(component: String): ImeSwitchResult {
        val s0 = state()
        if (!s0.grantHeld) {
            return result(
                "REFUSED_NO_GRANT",
                "WRITE_SECURE_SETTINGS grant not held; use Settings", s0
            )
        }
        if (s0.current == component) {
            return result("ALREADY_ACTIVE", "$component is already the active IME", s0)
        }
        // Ensure enabled (append only — never remove entries, except dead
        // RVG-package entries that are not the resolved id: the system
        // can never match them, e.g. the full-form id 1.3.5 wrote).
        if (!s0.enabled.contains(component)) {
            val base = if (component.startsWith(RVG_PACKAGE + "/")) {
                s0.enabled.filter {
                    !(it.startsWith(RVG_PACKAGE + "/") && it != component)
                }
            } else {
                s0.enabled
            }
            val joined = (base + component).joinToString(":")
            if (!safePut(ImeSettingsKeys.ENABLED_INPUT_METHODS, joined)) {
                return result(
                    "FAILED_WRITE", "could not write enabled_input_methods", state()
                )
            }
            val s1 = state()
            if (!s1.enabled.contains(component)) {
                return result(
                    "REFUSED_CANNOT_ENABLE", "$component could not be enabled", s1
                )
            }
        }
        if (!safePut(ImeSettingsKeys.DEFAULT_INPUT_METHOD, component)) {
            return result(
                "FAILED_WRITE", "could not write default_input_method", state()
            )
        }
        // Verify by poll against the system's ACTUAL current IME, not the
        // raw string: the system rejects an unknown id while the raw
        // string still shows what was written.
        val deadline = nowMs() + VERIFY_TIMEOUT_MS
        while (true) {
            if (currentImeValue() == component) {
                return result("SWITCHED", "active IME is now $component", state())
            }
            if (nowMs() >= deadline) {
                return result(
                    "FAILED_VERIFY",
                    "default_input_method did not read back as $component", state()
                )
            }
            sleepMs(VERIFY_INTERVAL_MS)
        }
    }

    private fun safeAll(): List<String> = try {
        allImes()
    } catch (_: Exception) {
        emptyList()
    }

    private fun safePut(key: String, value: String): Boolean = try {
        store.put(key, value)
    } catch (_: Exception) {
        false
    }

    private fun result(outcome: String, detail: String, s: ImeState) =
        ImeSwitchResult(outcome, detail, s.current, s.enabled)
}
