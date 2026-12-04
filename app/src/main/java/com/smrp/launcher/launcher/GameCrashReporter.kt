package com.smrp.launcher.launcher

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object GameCrashReporter {
    private const val CRASH_FILE_NAME = "last_game_crash.txt"

    private fun resolveCrashFile(context: Context): File? {
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir ?: return null
        return File(baseDir, CRASH_FILE_NAME)
    }

    @JvmStatic
    fun writeCrashMessage(context: Context?, title: String, details: String) {
        if (context == null) return
        runCatching {
            val file = resolveCrashFile(context) ?: return
            file.parentFile?.mkdirs()
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val abi = Build.SUPPORTED_ABIS.joinToString(", ")
            val report = buildString {
                appendLine(title)
                appendLine("Time: $timestamp")
                appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT})")
                appendLine("ABIs: $abi")
                appendLine()
                appendLine(details.trim())
            }
            file.writeText(report, Charsets.UTF_8)
        }
    }

    @JvmStatic
    fun writeCrash(context: Context?, thread: Thread?, throwable: Throwable) {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val threadLabel = thread?.name ?: "unknown"
        writeCrashMessage(
            context = context,
            title = "Game Launch Crash ($threadLabel)",
            details = sw.toString()
        )
    }

    @JvmStatic
    fun readAndClearLastCrash(context: Context): String? {
        return runCatching {
            val file = resolveCrashFile(context) ?: return null
            if (!file.exists() || file.length() <= 0L) {
                return null
            }
            val text = file.readText(Charsets.UTF_8).trim()
            file.delete()
            text.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }
}
