package com.example.util

import android.content.Context
import android.os.Build
import com.example.BuildConfig
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class CrashReport(
    val timestampMillis: Long,
    val formattedTime: String,
    val summary: String,
    val fullDetails: String
)

/**
 * Installs a lightweight process-wide UncaughtExceptionHandler that synchronously commits the last
 * crash reason + stack trace to SharedPreferences before delegating to the system handler.
 * On next launch, MainActivity displays a clear diagnostic dialog so silent closes never go
 * unexplained on tablets or phones.
 */
object CrashGuard {

    private const val PREFS_NAME = "quadribox_crash_guard"
    private const val KEY_TIMESTAMP = "last_crash_ts"
    private const val KEY_SUMMARY = "last_crash_summary"
    private const val KEY_DETAILS = "last_crash_details"

    private val installed = AtomicBoolean(false)
    private val handlingCrash = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (handlingCrash.compareAndSet(false, true)) {
                runCatching {
                    saveCrash(appContext, thread.name, throwable)
                }
            }
            if (previousHandler != null && previousHandler !== Thread.getDefaultUncaughtExceptionHandler()) {
                previousHandler.uncaughtException(thread, throwable)
            }
        }
    }

    internal fun buildCrashSummaryAndDetails(
        threadName: String,
        throwable: Throwable,
        appVersionName: String = BuildConfig.VERSION_NAME,
        appVersionCode: Int = BuildConfig.VERSION_CODE,
        deviceLabel: String = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT})"
    ): Pair<String, String> {
        val root = generateSequence(throwable) { it.cause }.last()
        val rootName = root::class.java.simpleName.ifBlank { root::class.java.name }
        val rawMsg = root.message?.trim().orEmpty()
        val summary = buildString {
            append(rootName)
            if (rawMsg.isNotBlank()) {
                append(": ")
                append(rawMsg.take(240))
            }
        }

        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val stackLines = sw.toString().lineSequence().take(28).joinToString("\n")
        val details = buildString {
            appendLine("QuadriBox v$appVersionName (Build $appVersionCode)")
            appendLine("Aparelho: $deviceLabel")
            appendLine("Thread: $threadName")
            appendLine("Erro: $summary")
            appendLine()
            append(stackLines)
        }.trim()

        return summary to details
    }

    private fun saveCrash(context: Context, threadName: String, throwable: Throwable) {
        val (summary, details) = buildCrashSummaryAndDetails(threadName, throwable)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // commit() writes synchronously to disk before process exits
        prefs.edit()
            .putLong(KEY_TIMESTAMP, System.currentTimeMillis())
            .putString(KEY_SUMMARY, summary)
            .putString(KEY_DETAILS, details)
            .commit()
    }

    fun consumeLastCrashReport(context: Context): CrashReport? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val summary = prefs.getString(KEY_SUMMARY, null)?.takeIf { it.isNotBlank() } ?: return null
        val details = prefs.getString(KEY_DETAILS, null).orEmpty()
        val ts = prefs.getLong(KEY_TIMESTAMP, 0L)
        prefs.edit().clear().apply()

        val formatted = if (ts > 0L) {
            SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault()).format(Date(ts))
        } else {
            "Sessão anterior"
        }
        return CrashReport(
            timestampMillis = ts,
            formattedTime = formatted,
            summary = summary,
            fullDetails = details.ifBlank { summary }
        )
    }
}
