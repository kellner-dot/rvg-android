package com.seth.rvgandroid

import android.content.Context
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 1.3.7: persisted crash diagnostics.
 *
 * Dec 16, 2026 diagnosis: tapping inside a populated Instagram caption
 * field killed the whole RVG process 3/3 (server uptime reset at each
 * drop, Android delisted the repeatedly-crashing accessibility
 * service) and left zero diagnostics — the crash had to be inferred
 * from uptime/unbind counters. This installs an uncaught-exception
 * handler that synchronously persists the last crash (time, thread,
 * exception + stack, truncated) to SharedPreferences before chaining
 * to the previous handler, so /rvd/status can report exactly what
 * died after the process restarts.
 */
object CrashDiagnostics {
    private const val PREFS = "rvg-crash"
    private const val K_AT = "lastCrashAtMs"
    private const val K_THREAD = "lastCrashThread"
    private const val K_SUMMARY = "lastCrashSummary"
    private const val K_STACK = "lastCrashStack"
    private const val K_COUNT = "crashCount"
    private const val MAX_STACK = 6000

    private val installed = AtomicBoolean(false)

    fun install(ctx: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                // commit(), not apply(): the process is about to die.
                prefs.edit()
                    .putLong(K_AT, System.currentTimeMillis())
                    .putString(K_THREAD, thread.name)
                    .putString(
                        K_SUMMARY,
                        error.javaClass.name + ": " + (error.message ?: "")
                    )
                    .putString(K_STACK, sw.toString().take(MAX_STACK))
                    .putInt(K_COUNT, prefs.getInt(K_COUNT, 0) + 1)
                    .commit()
            } catch (_: Throwable) {
                // Never mask the original crash.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        }
    }

    fun lastCrashAtMs(ctx: Context): Long =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(K_AT, 0)

    fun crashCount(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(K_COUNT, 0)

    fun lastCrashSummary(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_SUMMARY, null)

    fun lastCrashThread(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_THREAD, null)

    fun lastCrashStack(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_STACK, null)
}
