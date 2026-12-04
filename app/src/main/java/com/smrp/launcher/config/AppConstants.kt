package com.smrp.launcher.config

object AppConstants {
    // Locked server configuration (no custom IP or server list allowed)
    const val SERVER_NAME = "Test Server"
    const val SERVER_IP = "15.235.192.83"
    const val SERVER_PORT = 3333

    // TODO: Replace this placeholder URL with your hosted SA-MP mobile cache .zip link
    const val CACHE_ZIP_URL = "https://test-webhost.n0f.xyz/files.zip"

    // Marker file created in getExternalFilesDir(null) after successful extraction
    const val CACHE_MARKER_FILE = ".samp_cache_ready"
    const val CACHE_TEMP_ZIP_NAME = "files.zip.tmp"
    const val CACHE_META_FILE = "files.zip.meta"
    const val SAMP_INI_RELATIVE_PATH = "SAMP/settings.ini"

    // Nickname format: 3-24 chars using letters, numbers, _, [, ], ( )
    val NICKNAME_REGEX = Regex("""^[A-Za-z0-9_\[\]()]{3,24}$""")

    // Game launch mode:
    // false = launch installed external SA-MP client package (for testing)
    // true  = launch internal GameActivity stub with embedded native jniLibs (.so)
    const val USE_EMBEDDED_NATIVE = true

    // Target external SA-MP Android package when USE_EMBEDDED_NATIVE = false
    // Common packages: "ru.unisamp_mobile.game", "com.rockstargames.gtasa"
    const val TARGET_CLIENT_PACKAGE = "ru.unisamp_mobile.game"

    // UDP SA-MP query socket timeout
    const val QUERY_TIMEOUT_MS = 3000
}
