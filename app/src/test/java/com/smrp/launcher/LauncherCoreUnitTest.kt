package com.smrp.launcher

import com.samp.mobile.game.ui.LoadingScreen
import com.smrp.launcher.config.AppConstants
import com.smrp.launcher.data.CacheDownloadManager
import com.smrp.launcher.data.CachePhase
import com.smrp.launcher.data.CacheState
import com.smrp.launcher.data.DownloadMeta
import com.smrp.launcher.data.SampQueryClient
import com.smrp.launcher.data.SettingsIniWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LauncherCoreUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun lockedConstantsMatchSpecification() {
        assertEquals("Test Server", AppConstants.SERVER_NAME)
        assertEquals("15.235.192.83", AppConstants.SERVER_IP)
        assertEquals(3333, AppConstants.SERVER_PORT)
        assertEquals("https://test-webhost.n0f.xyz/files.zip", AppConstants.CACHE_ZIP_URL)
        assertTrue(AppConstants.USE_EMBEDDED_NATIVE)
    }

    @Test
    fun nicknameRegexValidatesExpectedFormats() {
        assertTrue(AppConstants.NICKNAME_REGEX.matches("John_Doe"))
        assertTrue(AppConstants.NICKNAME_REGEX.matches("[SMRP]Player_1"))
        assertTrue(AppConstants.NICKNAME_REGEX.matches("P_1"))
        assertTrue(AppConstants.NICKNAME_REGEX.matches("Test(Player)_99"))

        assertFalse(AppConstants.NICKNAME_REGEX.matches("ab"))
        assertFalse(AppConstants.NICKNAME_REGEX.matches("This_Nickname_Is_Too_Long_25"))
        assertFalse(AppConstants.NICKNAME_REGEX.matches("John Doe"))
        assertFalse(AppConstants.NICKNAME_REGEX.matches("John@Doe"))
    }

    @Test
    fun sampQueryClientBuildsAndParsesInfoPacket() {
        val client = SampQueryClient()
        val ipBytes = client.parseIpv4Bytes(AppConstants.SERVER_IP)
        val packet = client.buildQueryPacket(ipBytes, AppConstants.SERVER_PORT, 'i')

        assertEquals(11, packet.size)
        // 'S','A','M','P' + 15.235.192.83 + port 3333 LE (0x05, 0x0D) + 'i'
        assertArrayEquals(
            byteArrayOf(
                'S'.code.toByte(),
                'A'.code.toByte(),
                'M'.code.toByte(),
                'P'.code.toByte(),
                15.toByte(),
                235.toByte(),
                192.toByte(),
                83.toByte(),
                0x05.toByte(),
                0x0D.toByte(),
                'i'.code.toByte()
            ),
            packet
        )

        val response = buildMockInfoResponse(
            packetHeader = packet,
            passworded = false,
            players = 42,
            maxPlayers = 200,
            hostname = "SMRP Test Server",
            gamemode = "Roleplay v1.0",
            language = "English"
        )

        val status = client.parseInfoResponse(response, response.size, 37L)
        assertTrue(status.isOnline)
        assertEquals(42, status.players)
        assertEquals(200, status.maxPlayers)
        assertEquals(37L, status.pingMs)
        assertEquals("SMRP Test Server", status.hostNameFromServer)
        assertEquals("Roleplay v1.0", status.gameMode)
        assertEquals("English", status.language)
        assertFalse(status.isPassworded)
    }

    @Test
    fun sampQueryClientRejectsMalformedHeader() {
        val client = SampQueryClient()
        val bad = ByteArray(20) { 0 }
        val status = client.parseInfoResponse(bad, bad.size, 10L)
        assertFalse(status.isOnline)
    }

    @Test
    fun settingsIniWriterCreatesAndUpdatesClientSection() {
        val rootDir = tempFolder.newFolder("files")
        val iniFile = SettingsIniWriter.writeSettingsToDir(rootDir, "John_Doe")

        assertEquals(File(rootDir, "SAMP/settings.ini").absolutePath, iniFile.absolutePath)
        val created = iniFile.readText()
        assertTrue(created.contains("[client]"))
        assertTrue(created.contains("name=John_Doe"))
        assertTrue(created.contains("host=15.235.192.83"))
        assertTrue(created.contains("port=3333"))

        // Existing unrelated sections and keys must survive an update
        iniFile.writeText(
            """
            [client]
            name=Old_Name
            host=1.2.3.4
            port=7777
            fps=60

            [gui]
            Font=Arial
            """.trimIndent() + "\n"
        )

        SettingsIniWriter.writeSettingsToDir(rootDir, "Jane_Smith")
        val updated = iniFile.readText()
        assertTrue(updated.contains("name=Jane_Smith"))
        assertTrue(updated.contains("host=15.235.192.83"))
        assertTrue(updated.contains("port=3333"))
        assertTrue(updated.contains("fps=60"))
        assertTrue(updated.contains("[gui]"))
        assertTrue(updated.contains("Font=Arial"))
    }

    @Test
    fun contentRangeParserHandlesPartialAndUnsatisfiableHeaders() {
        val partial = CacheDownloadManager.parseContentRange("bytes 1048576-2097151/4194304")
        assertEquals(1048576L, partial?.start)
        assertEquals(2097151L, partial?.end)
        assertEquals(4194304L, partial?.total)

        val unknownTotal = CacheDownloadManager.parseContentRange("bytes 0-99/*")
        assertEquals(0L, unknownTotal?.start)
        assertEquals(99L, unknownTotal?.end)
        assertNull(unknownTotal?.total)

        val unsatisfiable = CacheDownloadManager.parseContentRange("bytes */4194304")
        assertNull(unsatisfiable?.start)
        assertEquals(4194304L, unsatisfiable?.total)

        assertNull(CacheDownloadManager.parseContentRange("invalid"))
        assertNull(CacheDownloadManager.parseContentRange(null))
    }

    @Test
    fun downloadMetaPersistsAndRestoresResumeState() {
        val metaFile = tempFolder.newFile("test.meta")
        val written = DownloadMeta(
            url = AppConstants.CACHE_ZIP_URL,
            versionToken = "etag:\"abc123\"",
            totalBytes = 52428800L,
            etag = "\"abc123\"",
            lastModified = "Thu, 03 Dec 2026 10:00:00 GMT",
            activeDownload = true
        )
        CacheDownloadManager.writeMeta(metaFile, written)

        val restored = CacheDownloadManager.readMeta(metaFile)
        assertEquals(written, restored)

        val pausedState = CacheState(
            phase = CachePhase.PAUSED,
            downloadedBytes = 1024L,
            totalBytes = 4096L
        )
        assertTrue(pausedState.canResume)

        val downloadingState = CacheState(
            phase = CachePhase.DOWNLOADING,
            downloadedBytes = 2048L,
            totalBytes = 4096L,
            speedBytesPerSec = 2L * 1024L * 1024L
        )
        assertEquals("2.00 MB/s", downloadingState.formattedSpeed)

        val emptyErrorState = CacheState(
            phase = CachePhase.ERROR,
            downloadedBytes = 0L,
            totalBytes = -1L
        )
        assertFalse(emptyErrorState.canResume)
    }

    @Test
    fun remoteVersionTokenPrioritizesEtagWithContentLengthFallback() {
        assertEquals(
            "etag:\"v2\"",
            CacheDownloadManager.buildRemoteVersionToken("\"v2\"", 1024L, "Thu, 03 Dec 2026 10:00:00 GMT")
        )
        assertEquals(
            "len:2048|lm:Thu, 03 Dec 2026 10:00:00 GMT",
            CacheDownloadManager.buildRemoteVersionToken(null, 2048L, "Thu, 03 Dec 2026 10:00:00 GMT")
        )
        assertNull(CacheDownloadManager.buildRemoteVersionToken("  ", -1L, null))
    }

    @Test
    fun zipExtractorStripsLeadingFilesPrefixAndBlocksZipSlip() {
        assertEquals("", CacheDownloadManager.normalizeZipEntryPath("files/"))
        assertEquals("texdb/gta3.img", CacheDownloadManager.normalizeZipEntryPath("files/texdb/gta3.img"))
        assertEquals("SAMP/settings.ini", CacheDownloadManager.normalizeZipEntryPath("./files/SAMP/settings.ini"))
        assertEquals("data/main.scm", CacheDownloadManager.normalizeZipEntryPath("files\\data\\main.scm"))
        assertEquals("audio/sfx.pak", CacheDownloadManager.normalizeZipEntryPath("audio/sfx.pak"))

        val zipFile = tempFolder.newFile("sample.zip")
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            zos.putNextEntry(ZipEntry("files/"))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("files/texdb/"))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("files/texdb/test.txt"))
            zos.write("texdb-content".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("files/SAMP/settings.ini"))
            zos.write("[client]\nname=Stub\n".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("data/maps.dat"))
            zos.write("data-content".toByteArray())
            zos.closeEntry()
        }

        val destDir = tempFolder.newFolder("extracted")
        val count = CacheDownloadManager.extractZipArchive(zipFile, destDir)
        assertTrue(count >= 3)
        assertFalse(File(destDir, "files").exists())
        assertEquals("texdb-content", File(destDir, "texdb/test.txt").readText())
        assertEquals("[client]\nname=Stub\n", File(destDir, "SAMP/settings.ini").readText())
        assertEquals("data-content", File(destDir, "data/maps.dat").readText())
        assertTrue(CacheDownloadManager.hasLocalGameFolders(destDir))

        val evilZip = tempFolder.newFile("evil.zip")
        ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
            zos.putNextEntry(ZipEntry("files/../../outside.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }

        var blocked = false
        try {
            CacheDownloadManager.extractZipArchive(evilZip, tempFolder.newFolder("evilDest"))
        } catch (_: SecurityException) {
            blocked = true
        }
        assertTrue(blocked)
    }

    @Test
    fun ensureGameDirectoriesCreatesSubdirsWithoutFalseCacheReady() {
        val rootDir = File(tempFolder.root, "external_files")
        val cacheDir = File(tempFolder.root, "app_cache")

        CacheDownloadManager.ensureGameDirectories(rootDir, cacheDir)

        assertTrue(rootDir.isDirectory)
        assertTrue(cacheDir.isDirectory)
        assertTrue(File(rootDir, "SAMP").isDirectory)
        assertTrue(File(rootDir, "texdb").isDirectory)
        assertTrue(File(rootDir, "models").isDirectory)
        assertTrue(File(rootDir, "data").isDirectory)
        assertTrue(File(rootDir, "audio").isDirectory)

        // Empty directories alone must not mark game files as ready
        assertFalse(CacheDownloadManager.hasLocalGameFolders(rootDir))

        // Writing SAMP/settings.ini alone must not mark game files as ready
        SettingsIniWriter.writeSettingsToDir(rootDir, "Player_One")
        assertFalse(CacheDownloadManager.hasLocalGameFolders(rootDir))

        // Adding a game file in texdb marks local game folders as present
        File(rootDir, "texdb/gta3.img").writeText("data")
        assertTrue(CacheDownloadManager.hasLocalGameFolders(rootDir))
    }

    @Test
    fun loadingScreenProgressAndCenterCropScalesWorkCleanly() {
        assertEquals(5, LoadingScreen.progressForElapsedMs(0L))
        val mid = LoadingScreen.progressForElapsedMs(3500L)
        assertTrue(mid in 30..80)
        assertEquals(
            LoadingScreen.MAX_PRE_READY_PROGRESS,
            LoadingScreen.progressForElapsedMs(60_000L)
        )

        val endpoint = "${AppConstants.SERVER_IP}:${AppConstants.SERVER_PORT}"
        assertEquals("Loading game assets...", LoadingScreen.statusForProgress(10, endpoint))
        assertEquals("Initializing SA-MP libraries...", LoadingScreen.statusForProgress(45, endpoint))
        assertEquals("Connecting to 15.235.192.83:3333...", LoadingScreen.statusForProgress(85, endpoint))
        assertEquals("Ready! Launching game...", LoadingScreen.statusForProgress(100, endpoint))

        // Wider 20:9 screen playing 16:9 video -> crops top/bottom by scaling Y > 1
        val wideScales = LoadingScreen.computeCenterCropScales(2400, 1080, 1920, 1080)!!
        assertEquals(1.0f, wideScales.first, 0.001f)
        assertEquals(1.25f, wideScales.second, 0.001f)

        // Square-ish 4:3 screen playing 16:9 video -> crops left/right by scaling X > 1
        val tallScales = LoadingScreen.computeCenterCropScales(1440, 1080, 1920, 1080)!!
        assertEquals(1.3333f, tallScales.first, 0.001f)
        assertEquals(1.0f, tallScales.second, 0.001f)

        assertNull(LoadingScreen.computeCenterCropScales(0, 1080, 1920, 1080))
    }

    private fun buildMockInfoResponse(
        packetHeader: ByteArray,
        passworded: Boolean,
        players: Int,
        maxPlayers: Int,
        hostname: String,
        gamemode: String,
        language: String
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(packetHeader)
        out.write(if (passworded) 1 else 0)
        out.write(players and 0xFF)
        out.write((players ushr 8) and 0xFF)
        out.write(maxPlayers and 0xFF)
        out.write((maxPlayers ushr 8) and 0xFF)
        writeLenPrefixed(out, hostname)
        writeLenPrefixed(out, gamemode)
        writeLenPrefixed(out, language)
        return out.toByteArray()
    }

    private fun writeLenPrefixed(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val len = bytes.size
        out.write(len and 0xFF)
        out.write((len ushr 8) and 0xFF)
        out.write((len ushr 16) and 0xFF)
        out.write((len ushr 24) and 0xFF)
        out.write(bytes)
    }
}
