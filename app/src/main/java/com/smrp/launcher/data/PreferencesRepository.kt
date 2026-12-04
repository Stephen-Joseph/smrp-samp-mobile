package com.smrp.launcher.data

import android.content.Context
import com.smrp.launcher.config.AppConstants

data class CachedVersionInfo(
    val url: String,
    val versionToken: String,
    val etag: String? = null,
    val contentLength: Long = -1L,
    val lastModified: String? = null
)

class PreferencesRepository(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getNickname(): String {
        return prefs.getString(KEY_NICKNAME, "") ?: ""
    }

    fun saveNickname(nickname: String) {
        prefs.edit().putString(KEY_NICKNAME, nickname.trim()).apply()
    }

    fun isValidNickname(nickname: String): Boolean {
        return AppConstants.NICKNAME_REGEX.matches(nickname.trim())
    }

    fun getCachedVersion(): CachedVersionInfo? {
        val url = prefs.getString(KEY_CACHE_URL, null) ?: return null
        val token = prefs.getString(KEY_CACHE_TOKEN, null) ?: return null
        return CachedVersionInfo(
            url = url,
            versionToken = token,
            etag = prefs.getString(KEY_CACHE_ETAG, null),
            contentLength = prefs.getLong(KEY_CACHE_CONTENT_LENGTH, -1L),
            lastModified = prefs.getString(KEY_CACHE_LAST_MODIFIED, null)
        )
    }

    fun saveCachedVersion(info: CachedVersionInfo) {
        prefs.edit()
            .putString(KEY_CACHE_URL, info.url)
            .putString(KEY_CACHE_TOKEN, info.versionToken)
            .putString(KEY_CACHE_ETAG, info.etag)
            .putLong(KEY_CACHE_CONTENT_LENGTH, info.contentLength)
            .putString(KEY_CACHE_LAST_MODIFIED, info.lastModified)
            .apply()
    }

    fun clearCachedVersion() {
        prefs.edit()
            .remove(KEY_CACHE_URL)
            .remove(KEY_CACHE_TOKEN)
            .remove(KEY_CACHE_ETAG)
            .remove(KEY_CACHE_CONTENT_LENGTH)
            .remove(KEY_CACHE_LAST_MODIFIED)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "smrp_launcher_prefs"
        const val KEY_NICKNAME = "player_nickname"
        const val KEY_CACHE_URL = "cache_zip_url"
        const val KEY_CACHE_TOKEN = "cache_version_token"
        const val KEY_CACHE_ETAG = "cache_etag"
        const val KEY_CACHE_CONTENT_LENGTH = "cache_content_length"
        const val KEY_CACHE_LAST_MODIFIED = "cache_last_modified"
    }
}
