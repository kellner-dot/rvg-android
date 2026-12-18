package com.seth.rvgandroid

import android.content.Context
import android.content.SharedPreferences

/**
 * SharedPreferences telemetry for the accessibility binding lifecycle, so a
 * drop is diagnosable instead of a bare boolean: when it last connected,
 * when it last unbound (and whether the secure setting still listed us then),
 * how many unbinds, when the process last died, and the rebind history.
 *
 * Also the [RebindHistory] for [RebindManager] (attempt accounting per
 * unbind episode; resets when the service connects).
 */
class BindingState private constructor(private val prefs: SharedPreferences) : RebindHistory {

    companion object {
        private const val PREFS = "rvg-binding"
        private const val K_CONNECTED_AT = "lastConnectedAtMs"
        private const val K_UNBIND_AT = "lastUnbindAtMs"
        private const val K_UNBIND_COUNT = "unbindCount"
        private const val K_UNBIND_LISTED = "wasListedAtLastUnbind"
        private const val K_DESTROY_AT = "lastDestroyAtMs"
        private const val K_ATTEMPTS = "rebindAttemptsInEpisode"
        private const val K_LAST_ATTEMPT = "lastRebindAttemptMs"
        private const val K_LAST_OUTCOME = "lastRebindOutcome"
        private const val K_KEEP_ENABLED = "keepAccessibilityEnabled"
        private const val K_KEEP_SET = "keepAccessibilityEnabledSet"

        fun from(ctx: Context): BindingState =
            BindingState(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }

    val lastConnectedAtMs: Long get() = prefs.getLong(K_CONNECTED_AT, 0)
    val lastUnbindAtMs: Long get() = prefs.getLong(K_UNBIND_AT, 0)
    val unbindCount: Int get() = prefs.getInt(K_UNBIND_COUNT, 0)
    val wasListedAtLastUnbind: Boolean get() = prefs.getBoolean(K_UNBIND_LISTED, false)
    val lastDestroyAtMs: Long get() = prefs.getLong(K_DESTROY_AT, 0)
    val lastOutcome: String? get() = prefs.getString(K_LAST_OUTCOME, null)
    /** 1.3.8 opt-in: Seth explicitly asked the watchdog to restore the
     *  listing if the system strips it. Cleared on a deliberate Settings
     *  toggle-off.
     *  1.3.9: DEFAULT ON. The 1.3.8 opt-in never got its one finger tap,
     *  so strips #28/#29 stayed finger-only recoveries even though Seth
     *  had ordered the behavior. His explicit order Dec 17, 2026
     *  ("Diagnose and fix with an update") makes keep-enabled the shipped
     *  default on his own device: until a value is EXPLICITLY stored
     *  (toggle in MainActivity, or the deliberate-off clear), the
     *  watchdog treats keep-enabled as ON. An explicit OFF is always
     *  honored and never overridden. */
    val keepEnabled: Boolean
        get() = if (prefs.contains(K_KEEP_SET)) prefs.getBoolean(K_KEEP_ENABLED, true) else true
    /** True once a keep-enabled value has been explicitly stored. */
    val keepEnabledExplicit: Boolean get() = prefs.contains(K_KEEP_SET)
    fun setKeepEnabled(on: Boolean) {
        prefs.edit().putBoolean(K_KEEP_ENABLED, on).putBoolean(K_KEEP_SET, true).apply()
    }

    override fun attemptsInEpisode(): Int = prefs.getInt(K_ATTEMPTS, 0)
    override fun lastAttemptMs(): Long = prefs.getLong(K_LAST_ATTEMPT, 0)

    override fun recordAttempt(nowMs: Long) {
        prefs.edit()
            .putInt(K_ATTEMPTS, attemptsInEpisode() + 1)
            .putLong(K_LAST_ATTEMPT, nowMs)
            .putString(K_LAST_OUTCOME, "ATTEMPT")
            .apply()
    }

    override fun recordOutcome(outcome: String) {
        prefs.edit().putString(K_LAST_OUTCOME, outcome).apply()
    }

    override fun recordConnected(nowMs: Long) {
        prefs.edit()
            .putLong(K_CONNECTED_AT, nowMs)
            .putInt(K_ATTEMPTS, 0)
            .putString(K_LAST_OUTCOME, "CONNECTED")
            .apply()
    }

    fun recordUnbind(nowMs: Long, listed: Boolean) {
        prefs.edit()
            .putLong(K_UNBIND_AT, nowMs)
            .putInt(K_UNBIND_COUNT, unbindCount + 1)
            .putBoolean(K_UNBIND_LISTED, listed)
            .apply()
    }

    fun recordDestroy(nowMs: Long) {
        prefs.edit().putLong(K_DESTROY_AT, nowMs).apply()
    }
}
