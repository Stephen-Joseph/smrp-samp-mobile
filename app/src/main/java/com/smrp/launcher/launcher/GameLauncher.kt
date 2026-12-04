package com.smrp.launcher.launcher

import android.content.Context
import android.content.Intent
import com.samp.mobile.game.SAMP
import com.smrp.launcher.config.AppConstants
import com.smrp.launcher.data.SettingsIniWriter

sealed class LaunchResult {
    data object LaunchedExternal : LaunchResult()
    data object LaunchedEmbedded : LaunchResult()
    data class ExternalClientNotInstalled(val packageName: String) : LaunchResult()
    data class LaunchError(val message: String) : LaunchResult()
}

object GameLauncher {

    /**
     * Persists `SAMP/settings.ini` and launches either the embedded native `SAMP` activity
     * or the configured external SA-MP Android package depending on [AppConstants.USE_EMBEDDED_NATIVE].
     */
    fun launch(context: Context, nickname: String): LaunchResult {
        return try {
            SettingsIniWriter.writeSettings(context, nickname)

            if (AppConstants.USE_EMBEDDED_NATIVE) {
                val intent = Intent(context, SAMP::class.java)
                context.startActivity(intent)
                LaunchResult.LaunchedEmbedded
            } else {
                val launchIntent = context.packageManager
                    .getLaunchIntentForPackage(AppConstants.TARGET_CLIENT_PACKAGE)

                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)
                    LaunchResult.LaunchedExternal
                } else {
                    LaunchResult.ExternalClientNotInstalled(AppConstants.TARGET_CLIENT_PACKAGE)
                }
            }
        } catch (e: Exception) {
            LaunchResult.LaunchError(e.localizedMessage ?: "Failed to launch game")
        }
    }
}
