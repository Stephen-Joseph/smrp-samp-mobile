package com.smrp.launcher.data

import android.content.Context
import com.smrp.launcher.config.AppConstants
import java.io.File

object SettingsIniWriter {

    /**
     * Writes or updates `SAMP/settings.ini` inside `context.getExternalFilesDir(null)`
     * with the locked server host/port and validated player nickname.
     */
    fun writeSettings(context: Context, nickname: String): File {
        val rootDir = context.getExternalFilesDir(null)
            ?: throw IllegalStateException("External app files directory is unavailable.")
        return writeSettingsToDir(rootDir, nickname)
    }

    internal fun writeSettingsToDir(rootDir: File, nickname: String): File {
        val iniFile = File(rootDir, AppConstants.SAMP_INI_RELATIVE_PATH)
        iniFile.parentFile?.mkdirs()

        val cleanNick = nickname.trim()
        val updatedContent = if (iniFile.exists()) {
            mergeClientSection(iniFile.readLines(), cleanNick)
        } else {
            buildDefaultIni(cleanNick)
        }

        iniFile.writeText(updatedContent, Charsets.UTF_8)
        return iniFile
    }

    private fun buildDefaultIni(nickname: String): String {
        return buildString {
            appendLine("[client]")
            appendLine("name=$nickname")
            appendLine("host=${AppConstants.SERVER_IP}")
            appendLine("port=${AppConstants.SERVER_PORT}")
        }
    }

    private fun mergeClientSection(existingLines: List<String>, nickname: String): String {
        val output = mutableListOf<String>()
        var inClientSection = false
        var sawClientSection = false
        var wroteName = false
        var wroteHost = false
        var wrotePort = false

        fun flushMissingClientKeys() {
            if (!wroteName) output.add("name=$nickname")
            if (!wroteHost) output.add("host=${AppConstants.SERVER_IP}")
            if (!wrotePort) output.add("port=${AppConstants.SERVER_PORT}")
        }

        for (rawLine in existingLines) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                if (inClientSection) {
                    flushMissingClientKeys()
                    inClientSection = false
                }
                if (trimmed.equals("[client]", ignoreCase = true)) {
                    sawClientSection = true
                    inClientSection = true
                    output.add("[client]")
                } else {
                    output.add(rawLine)
                }
                continue
            }

            if (inClientSection && trimmed.contains("=") && !trimmed.startsWith(";") && !trimmed.startsWith("#")) {
                val key = trimmed.substringBefore("=").trim().lowercase()
                when (key) {
                    "name" -> {
                        output.add("name=$nickname")
                        wroteName = true
                    }
                    "host" -> {
                        output.add("host=${AppConstants.SERVER_IP}")
                        wroteHost = true
                    }
                    "port" -> {
                        output.add("port=${AppConstants.SERVER_PORT}")
                        wrotePort = true
                    }
                    else -> output.add(rawLine)
                }
            } else {
                output.add(rawLine)
            }
        }

        if (inClientSection) {
            flushMissingClientKeys()
        } else if (!sawClientSection) {
            if (output.isNotEmpty() && output.last().isNotBlank()) {
                output.add("")
            }
            output.add("[client]")
            output.add("name=$nickname")
            output.add("host=${AppConstants.SERVER_IP}")
            output.add("port=${AppConstants.SERVER_PORT}")
        }

        return output.joinToString(separator = "\n", postfix = "\n")
    }
}
