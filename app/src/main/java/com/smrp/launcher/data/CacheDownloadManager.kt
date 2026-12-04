package com.smrp.launcher.data

import android.content.Context
import com.smrp.launcher.config.AppConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.Properties
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

enum class CachePhase {
    CHECKING,
    MISSING,
    PAUSED,
    DOWNLOADING,
    EXTRACTING,
    READY,
    ERROR
}

data class CacheState(
    val phase: CachePhase = CachePhase.CHECKING,
    val statusText: String = "Checking files...",
    val progress: Float = 0f,
    val isIndeterminate: Boolean = true,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = -1L,
    val errorMessage: String? = null,
    val cacheDirectoryPath: String = ""
) {
    val percentage: Int
        get() = (progress * 100f).toInt().coerceIn(0, 100)

    val formattedSizeProgress: String
        get() {
            val downMb = formatMb(downloadedBytes)
            return if (totalBytes > 0L) {
                "$downMb / ${formatMb(totalBytes)} MB"
            } else if (downloadedBytes > 0L) {
                "$downMb MB / -- MB"
            } else {
                ""
            }
        }

    val formattedSpeed: String
        get() {
            if (phase != CachePhase.DOWNLOADING || speedBytesPerSec < 0L) return ""
            val mbPerSec = speedBytesPerSec / (1024.0 * 1024.0)
            return String.format(Locale.US, "%.2f MB/s", mbPerSec)
        }

    val isBusy: Boolean
        get() = phase == CachePhase.CHECKING ||
            phase == CachePhase.DOWNLOADING ||
            phase == CachePhase.EXTRACTING

    val isReady: Boolean
        get() = phase == CachePhase.READY

    val canResume: Boolean
        get() = downloadedBytes > 0L &&
            (phase == CachePhase.PAUSED || phase == CachePhase.ERROR)

    private fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f", mb)
    }
}

sealed class CacheCheckStatus {
    data object UpToDate : CacheCheckStatus()
    data class NeedsDownload(
        val forceCleanStart: Boolean,
        val autoStart: Boolean
    ) : CacheCheckStatus()
    data class OfflineUsingLocal(val message: String) : CacheCheckStatus()
    data class Failed(val errorMessage: String) : CacheCheckStatus()
}

internal data class ContentRangeInfo(
    val start: Long?,
    val end: Long?,
    val total: Long?
)

internal data class RemoteCacheMetadata(
    val versionToken: String?,
    val etag: String?,
    val contentLength: Long,
    val lastModified: String?
)

internal data class DownloadMeta(
    val url: String,
    val versionToken: String? = null,
    val totalBytes: Long = -1L,
    val etag: String? = null,
    val lastModified: String? = null,
    val activeDownload: Boolean = false
)

class CacheDownloadManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val preferences = PreferencesRepository(appContext)

    private val okHttpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val isDownloadRunning = AtomicBoolean(false)

    @Volatile
    private var activeCall: Call? = null

    private val _state = MutableStateFlow(
        CacheState(
            cacheDirectoryPath = appContext.getExternalFilesDir(null)?.absolutePath ?: "Unavailable"
        )
    )
    val state: StateFlow<CacheState> = _state.asStateFlow()

    suspend fun checkForUpdates(): CacheCheckStatus = withContext(Dispatchers.IO) {
        if (isDownloadRunning.get()) {
            return@withContext CacheCheckStatus.NeedsDownload(
                forceCleanStart = false,
                autoStart = false
            )
        }

        val rootDir = appContext.getExternalFilesDir(null)
        if (rootDir == null) {
            _state.value = CacheState(
                phase = CachePhase.ERROR,
                statusText = "Storage unavailable",
                isIndeterminate = false,
                errorMessage = "External app files directory could not be accessed."
            )
            return@withContext CacheCheckStatus.Failed("External app files directory is unavailable.")
        }

        cleanupLegacyTempFiles(rootDir)
        ensureGameDirectories(rootDir, appContext.cacheDir)

        _state.value = CacheState(
            phase = CachePhase.CHECKING,
            statusText = "Checking files...",
            isIndeterminate = true,
            cacheDirectoryPath = rootDir.absolutePath
        )

        val savedVersion = preferences.getCachedVersion()
        val localFoldersExist = hasLocalGameFolders(rootDir)
        val localCacheValid = localFoldersExist &&
            savedVersion != null &&
            savedVersion.url == AppConstants.CACHE_ZIP_URL

        val tempZipFile = File(appContext.cacheDir, AppConstants.CACHE_TEMP_ZIP_NAME)
        val metaFile = File(appContext.cacheDir, AppConstants.CACHE_META_FILE)

        val remoteResult = runCatching { fetchRemoteMetadata(AppConstants.CACHE_ZIP_URL) }

        remoteResult.onSuccess { remote ->
            val remoteToken = remote.versionToken
            val versionMatches = localCacheValid &&
                (remoteToken == null || savedVersion?.versionToken == remoteToken)

            if (versionMatches) {
                deleteTempArtifacts(appContext.cacheDir)
                _state.value = CacheState(
                    phase = CachePhase.READY,
                    statusText = "Ready to Play",
                    progress = 1f,
                    isIndeterminate = false,
                    cacheDirectoryPath = rootDir.absolutePath
                )
                return@withContext CacheCheckStatus.UpToDate
            }

            // Local files missing or server ETag/Content-Length changed
            val serverChanged = savedVersion != null &&
                remoteToken != null &&
                savedVersion.versionToken != remoteToken

            val partialMeta = readMeta(metaFile)
            val partialMatchesRemote = tempZipFile.exists() &&
                tempZipFile.length() > 0L &&
                partialMeta != null &&
                partialMeta.url == AppConstants.CACHE_ZIP_URL &&
                (remoteToken == null || partialMeta.versionToken == null || partialMeta.versionToken == remoteToken)

            if (partialMatchesRemote && partialMeta?.activeDownload == false && !serverChanged) {
                val existingBytes = tempZipFile.length()
                val totalBytes = if (remote.contentLength > 0L) remote.contentLength else partialMeta.totalBytes
                val hasKnownTotal = totalBytes > 0L
                val fraction = if (hasKnownTotal) {
                    (existingBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val pct = (fraction * 100f).toInt().coerceIn(0, 100)

                _state.value = CacheState(
                    phase = CachePhase.PAUSED,
                    statusText = if (hasKnownTotal) "Paused ($pct%)" else "Paused (Resume available)",
                    progress = fraction,
                    isIndeterminate = !hasKnownTotal,
                    downloadedBytes = existingBytes,
                    totalBytes = totalBytes,
                    cacheDirectoryPath = rootDir.absolutePath
                )
                return@withContext CacheCheckStatus.NeedsDownload(
                    forceCleanStart = false,
                    autoStart = false
                )
            }

            val forceCleanStart = serverChanged || !partialMatchesRemote
            if (forceCleanStart) {
                deleteTempArtifacts(appContext.cacheDir)
            }

            _state.value = CacheState(
                phase = CachePhase.MISSING,
                statusText = if (serverChanged) "Update available" else "Game files required",
                progress = 0f,
                isIndeterminate = false,
                cacheDirectoryPath = rootDir.absolutePath
            )
            return@withContext CacheCheckStatus.NeedsDownload(
                forceCleanStart = forceCleanStart,
                autoStart = true
            )
        }

        val err = remoteResult.exceptionOrNull()
        if (localCacheValid) {
            _state.value = CacheState(
                phase = CachePhase.READY,
                statusText = "Ready to Play",
                progress = 1f,
                isIndeterminate = false,
                cacheDirectoryPath = rootDir.absolutePath
            )
            return@withContext CacheCheckStatus.OfflineUsingLocal(
                err?.localizedMessage ?: "Offline mode: using local game files"
            )
        }

        val partialMeta = readMeta(metaFile)
        if (tempZipFile.exists() &&
            tempZipFile.length() > 0L &&
            partialMeta != null &&
            partialMeta.url == AppConstants.CACHE_ZIP_URL
        ) {
            val existingBytes = tempZipFile.length()
            val totalBytes = partialMeta.totalBytes
            val hasKnownTotal = totalBytes > 0L
            val fraction = if (hasKnownTotal) {
                (existingBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            _state.value = CacheState(
                phase = CachePhase.PAUSED,
                statusText = "Paused (Resume available)",
                progress = fraction,
                isIndeterminate = !hasKnownTotal,
                downloadedBytes = existingBytes,
                totalBytes = totalBytes,
                errorMessage = err?.localizedMessage,
                cacheDirectoryPath = rootDir.absolutePath
            )
            return@withContext CacheCheckStatus.NeedsDownload(
                forceCleanStart = false,
                autoStart = partialMeta.activeDownload
            )
        }

        val errorMsg = err?.localizedMessage ?: "Unable to reach update server"
        _state.value = CacheState(
            phase = CachePhase.ERROR,
            statusText = "Check failed",
            progress = 0f,
            isIndeterminate = false,
            errorMessage = errorMsg,
            cacheDirectoryPath = rootDir.absolutePath
        )
        CacheCheckStatus.Failed(errorMsg)
    }

    fun abortActiveNetworkCall() {
        activeCall?.cancel()
    }

    suspend fun downloadAndExtract(forceRedownload: Boolean = false) = withContext(Dispatchers.IO) {
        if (!isDownloadRunning.compareAndSet(false, true)) {
            return@withContext
        }

        val rootDir = appContext.getExternalFilesDir(null)
        if (rootDir == null) {
            isDownloadRunning.set(false)
            _state.value = CacheState(
                phase = CachePhase.ERROR,
                statusText = "Storage unavailable",
                isIndeterminate = false,
                errorMessage = "External app files directory is unavailable."
            )
            return@withContext
        }

        ensureGameDirectories(rootDir, appContext.cacheDir)

        val markerFile = File(rootDir, AppConstants.CACHE_MARKER_FILE)
        val tempZipFile = File(appContext.cacheDir, AppConstants.CACHE_TEMP_ZIP_NAME)
        val metaFile = File(appContext.cacheDir, AppConstants.CACHE_META_FILE)

        try {
            if (forceRedownload) {
                preferences.clearCachedVersion()
                if (markerFile.exists()) markerFile.delete()
                deleteTempArtifacts(appContext.cacheDir)
            }

            val downloadedMeta = downloadZipResumable(tempZipFile, metaFile, rootDir.absolutePath)
            extractZipWithProgress(tempZipFile, rootDir)

            val savedToken = downloadedMeta.versionToken
                ?: buildRemoteVersionToken(
                    etag = downloadedMeta.etag,
                    contentLength = downloadedMeta.totalBytes.takeIf { it > 0L } ?: tempZipFile.length(),
                    lastModified = downloadedMeta.lastModified
                )
                ?: "size:${tempZipFile.length()}"

            preferences.saveCachedVersion(
                CachedVersionInfo(
                    url = AppConstants.CACHE_ZIP_URL,
                    versionToken = savedToken,
                    etag = downloadedMeta.etag,
                    contentLength = downloadedMeta.totalBytes,
                    lastModified = downloadedMeta.lastModified
                )
            )

            markerFile.writeText(
                "verified_at=${System.currentTimeMillis()}\nversion=$savedToken\nsource=${AppConstants.CACHE_ZIP_URL}\n",
                Charsets.UTF_8
            )
            // Ensure SAMP/settings.ini exists immediately after cache extraction
            val activeNickname = preferences.getNickname().ifBlank { "Player_Test" }
            SettingsIniWriter.writeSettingsToDir(rootDir, activeNickname)
            deleteTempArtifacts(appContext.cacheDir)

            _state.value = CacheState(
                phase = CachePhase.READY,
                statusText = "Ready to Play",
                progress = 1f,
                isIndeterminate = false,
                cacheDirectoryPath = rootDir.absolutePath
            )
        } catch (ce: CancellationException) {
            markPausedState(tempZipFile, metaFile, rootDir.absolutePath)
            throw ce
        } catch (ze: ZipException) {
            deleteTempArtifacts(appContext.cacheDir)
            _state.value = CacheState(
                phase = CachePhase.ERROR,
                statusText = "Archive error",
                progress = 0f,
                isIndeterminate = false,
                errorMessage = ze.localizedMessage ?: "Downloaded archive was corrupted. Tap Retry.",
                cacheDirectoryPath = rootDir.absolutePath
            )
        } catch (eof: EOFException) {
            deleteTempArtifacts(appContext.cacheDir)
            _state.value = CacheState(
                phase = CachePhase.ERROR,
                statusText = "Archive incomplete",
                progress = 0f,
                isIndeterminate = false,
                errorMessage = eof.localizedMessage ?: "Archive ended unexpectedly. Tap Retry.",
                cacheDirectoryPath = rootDir.absolutePath
            )
        } catch (e: Exception) {
            val existingMeta = readMeta(metaFile)
            if (existingMeta != null) {
                writeMeta(metaFile, existingMeta.copy(activeDownload = false))
            }
            val partialBytes = if (tempZipFile.exists()) tempZipFile.length() else 0L
            val totalBytes = existingMeta?.totalBytes ?: -1L
            val hasKnownTotal = totalBytes > 0L
            val fraction = if (hasKnownTotal && partialBytes > 0L) {
                (partialBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }

            _state.value = CacheState(
                phase = CachePhase.ERROR,
                statusText = if (partialBytes > 0L) "Download interrupted" else "Download failed",
                progress = fraction,
                isIndeterminate = false,
                downloadedBytes = partialBytes,
                totalBytes = totalBytes,
                errorMessage = e.localizedMessage ?: "Failed to download or extract game files",
                cacheDirectoryPath = rootDir.absolutePath
            )
        } finally {
            activeCall = null
            isDownloadRunning.set(false)
        }
    }

    private fun fetchRemoteMetadata(url: String): RemoteCacheMetadata {
        val headRequest = Request.Builder()
            .url(url)
            .head()
            .header("Accept-Encoding", "identity")
            .build()

        val headCall = okHttpClient.newCall(headRequest)
        activeCall = headCall
        headCall.execute().use { response ->
            if (response.isSuccessful) {
                return extractRemoteMetadata(response, fallbackContentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L)
            }
            if (response.code != 405 && response.code != 501) {
                throw IOException("HTTP ${response.code}: ${response.message.ifBlank { "HEAD check failed" }}")
            }
        }

        // Some hosts disable HEAD; probe headers using a 1-byte range GET
        val rangeProbeRequest = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=0-0")
            .header("Accept-Encoding", "identity")
            .build()

        val probeCall = okHttpClient.newCall(rangeProbeRequest)
        activeCall = probeCall
        probeCall.execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${response.message.ifBlank { "Update check failed" }}")
            }
            val contentRangeTotal = parseContentRange(response.header("Content-Range"))?.total
            val contentLength = contentRangeTotal
                ?: response.header("Content-Length")?.toLongOrNull()
                ?: -1L
            return extractRemoteMetadata(response, fallbackContentLength = contentLength)
        }
    }

    private fun extractRemoteMetadata(response: Response, fallbackContentLength: Long): RemoteCacheMetadata {
        val etag = response.header("ETag")?.trim()?.ifEmpty { null }
        val lastModified = response.header("Last-Modified")?.trim()?.ifEmpty { null }
        val token = buildRemoteVersionToken(etag, fallbackContentLength, lastModified)
        return RemoteCacheMetadata(
            versionToken = token,
            etag = etag,
            contentLength = fallbackContentLength,
            lastModified = lastModified
        )
    }

    private fun markPausedState(tempZipFile: File, metaFile: File, rootPath: String) {
        val existingMeta = readMeta(metaFile)
        if (existingMeta != null) {
            writeMeta(metaFile, existingMeta.copy(activeDownload = false))
        }
        val partialBytes = if (tempZipFile.exists()) tempZipFile.length() else 0L
        if (partialBytes > 0L && existingMeta != null && existingMeta.url == AppConstants.CACHE_ZIP_URL) {
            val totalBytes = existingMeta.totalBytes
            val hasKnownTotal = totalBytes > 0L
            val fraction = if (hasKnownTotal) {
                (partialBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            val pct = (fraction * 100f).toInt().coerceIn(0, 100)
            _state.value = CacheState(
                phase = CachePhase.PAUSED,
                statusText = if (hasKnownTotal) "Paused ($pct%)" else "Paused (Resume available)",
                progress = fraction,
                isIndeterminate = !hasKnownTotal,
                downloadedBytes = partialBytes,
                totalBytes = totalBytes,
                cacheDirectoryPath = rootPath
            )
        } else {
            _state.value = CacheState(
                phase = CachePhase.MISSING,
                statusText = "Game files required",
                progress = 0f,
                isIndeterminate = false,
                cacheDirectoryPath = rootPath
            )
        }
    }

    private suspend fun downloadZipResumable(
        destZip: File,
        metaFile: File,
        rootPath: String,
        allowFreshRetry: Boolean = true
    ): DownloadMeta {
        var existingMeta = readMeta(metaFile)
        var existingBytes = if (destZip.exists()) destZip.length() else 0L

        if (existingMeta == null || existingMeta.url != AppConstants.CACHE_ZIP_URL) {
            if (destZip.exists()) destZip.delete()
            if (metaFile.exists()) metaFile.delete()
            existingMeta = null
            existingBytes = 0L
        } else if (existingMeta.totalBytes > 0L) {
            if (existingBytes == existingMeta.totalBytes) {
                val updated = existingMeta.copy(activeDownload = true)
                writeMeta(metaFile, updated)
                return updated
            } else if (existingBytes > existingMeta.totalBytes) {
                destZip.delete()
                existingBytes = 0L
            }
        }

        val initialTotal = existingMeta?.totalBytes ?: -1L
        val initialHasTotal = existingBytes > 0L && initialTotal > 0L
        val initialFraction = if (initialHasTotal) {
            (existingBytes.toFloat() / initialTotal.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        _state.value = CacheState(
            phase = CachePhase.DOWNLOADING,
            statusText = if (existingBytes > 0L) "Resuming download..." else "Downloading...",
            progress = initialFraction,
            isIndeterminate = !initialHasTotal,
            downloadedBytes = existingBytes,
            totalBytes = initialTotal,
            speedBytesPerSec = 0L,
            cacheDirectoryPath = rootPath
        )

        writeMeta(
            metaFile,
            (existingMeta ?: DownloadMeta(url = AppConstants.CACHE_ZIP_URL)).copy(activeDownload = true)
        )

        val requestBuilder = Request.Builder()
            .url(AppConstants.CACHE_ZIP_URL)
            .header("Accept-Encoding", "identity")

        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
            val ifRangeToken = existingMeta?.etag?.takeIf { it.isNotBlank() && !it.startsWith("W/") }
                ?: existingMeta?.lastModified?.takeIf { it.isNotBlank() }
            if (ifRangeToken != null) {
                requestBuilder.header("If-Range", ifRangeToken)
            }
        }

        val call = okHttpClient.newCall(requestBuilder.build())
        activeCall = call

        call.execute().use { response ->
            if (response.code == 416) {
                val rangeInfo = parseContentRange(response.header("Content-Range"))
                if (rangeInfo?.total != null && rangeInfo.total > 0L && existingBytes == rangeInfo.total) {
                    val etag = response.header("ETag") ?: existingMeta?.etag
                    val lastModified = response.header("Last-Modified") ?: existingMeta?.lastModified
                    val completedMeta = DownloadMeta(
                        url = AppConstants.CACHE_ZIP_URL,
                        versionToken = buildRemoteVersionToken(etag, rangeInfo.total, lastModified),
                        totalBytes = rangeInfo.total,
                        etag = etag,
                        lastModified = lastModified,
                        activeDownload = true
                    )
                    writeMeta(metaFile, completedMeta)
                    return completedMeta
                }
                if (allowFreshRetry) {
                    if (destZip.exists()) destZip.delete()
                    if (metaFile.exists()) metaFile.delete()
                    return downloadZipResumable(destZip, metaFile, rootPath, allowFreshRetry = false)
                }
                throw IOException("HTTP 416: Range not satisfiable")
            }

            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}: ${response.message.ifBlank { "Unable to download cache archive" }}")
            }

            val body = response.body ?: throw IOException("Empty response body from server")
            val isPartial = response.code == 206 && existingBytes > 0L
            val contentRange = if (isPartial) parseContentRange(response.header("Content-Range")) else null

            if (isPartial && contentRange?.start != null && contentRange.start != existingBytes) {
                if (allowFreshRetry) {
                    response.close()
                    if (destZip.exists()) destZip.delete()
                    if (metaFile.exists()) metaFile.delete()
                    return downloadZipResumable(destZip, metaFile, rootPath, allowFreshRetry = false)
                }
                throw IOException("Server returned mismatched byte range start (${contentRange.start} != $existingBytes)")
            }

            val startOffset = if (isPartial) existingBytes else 0L
            val totalBytes = if (isPartial) {
                contentRange?.total
                    ?: if (body.contentLength() > 0L) existingBytes + body.contentLength()
                    else (existingMeta?.totalBytes ?: -1L)
            } else {
                body.contentLength()
            }

            val etag = response.header("ETag")?.trim()?.ifEmpty { null }
                ?: if (isPartial) existingMeta?.etag else null
            val lastModified = response.header("Last-Modified")?.trim()?.ifEmpty { null }
                ?: if (isPartial) existingMeta?.lastModified else null
            val versionToken = buildRemoteVersionToken(etag, totalBytes, lastModified)

            val newMeta = DownloadMeta(
                url = AppConstants.CACHE_ZIP_URL,
                versionToken = versionToken,
                totalBytes = totalBytes,
                etag = etag,
                lastModified = lastModified,
                activeDownload = true
            )
            writeMeta(metaFile, newMeta)

            val hasKnownTotal = totalBytes > 0L

            body.byteStream().use { input ->
                FileOutputStream(destZip, isPartial).use { output ->
                    val buffer = ByteArray(32 * 1024)
                    var bytesReadTotal = startOffset
                    var lastEmitMs = System.currentTimeMillis()
                    var lastSpeedSampleMs = lastEmitMs
                    var bytesSinceSpeedSample = 0L
                    var smoothedSpeedBytesPerSec = 0L

                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        bytesReadTotal += read
                        bytesSinceSpeedSample += read

                        val now = System.currentTimeMillis()
                        val speedWindowMs = now - lastSpeedSampleMs
                        if (speedWindowMs >= 350L) {
                            val instantBps = (bytesSinceSpeedSample * 1000L) / speedWindowMs
                            smoothedSpeedBytesPerSec = if (smoothedSpeedBytesPerSec == 0L) {
                                instantBps
                            } else {
                                ((smoothedSpeedBytesPerSec * 3L) + (instantBps * 2L)) / 5L
                            }
                            lastSpeedSampleMs = now
                            bytesSinceSpeedSample = 0L
                        }

                        if (now - lastEmitMs >= 100L || (hasKnownTotal && bytesReadTotal == totalBytes)) {
                            lastEmitMs = now
                            val fraction = if (hasKnownTotal) {
                                (bytesReadTotal.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            _state.value = CacheState(
                                phase = CachePhase.DOWNLOADING,
                                statusText = "Downloading...",
                                progress = fraction,
                                isIndeterminate = !hasKnownTotal,
                                downloadedBytes = bytesReadTotal,
                                totalBytes = totalBytes,
                                speedBytesPerSec = smoothedSpeedBytesPerSec,
                                cacheDirectoryPath = rootPath
                            )
                        }
                    }
                    output.flush()
                }
            }
            return newMeta
        }
    }

    private suspend fun extractZipWithProgress(zipFile: File, destDir: File) {
        val zipSizeBytes = zipFile.length().coerceAtLeast(1L)
        var lastEmitMs = 0L

        _state.value = CacheState(
            phase = CachePhase.EXTRACTING,
            statusText = "Extracting...",
            progress = 0f,
            isIndeterminate = false,
            downloadedBytes = 0L,
            totalBytes = zipSizeBytes,
            cacheDirectoryPath = destDir.absolutePath
        )

        val currentContext = currentCoroutineContext()
        extractZipArchive(
            zipFile = zipFile,
            destDir = destDir,
            checkActive = { currentContext.ensureActive() },
            onBytesProcessed = { bytesProcessed ->
                val now = System.currentTimeMillis()
                if (now - lastEmitMs >= 80L || bytesProcessed >= zipSizeBytes) {
                    lastEmitMs = now
                    val clamped = bytesProcessed.coerceAtMost(zipSizeBytes)
                    val fraction = (clamped.toFloat() / zipSizeBytes.toFloat()).coerceIn(0f, 1f)
                    _state.value = CacheState(
                        phase = CachePhase.EXTRACTING,
                        statusText = "Extracting...",
                        progress = fraction,
                        isIndeterminate = false,
                        downloadedBytes = clamped,
                        totalBytes = zipSizeBytes,
                        cacheDirectoryPath = destDir.absolutePath
                    )
                }
            }
        )
    }

    private fun deleteTempArtifacts(dir: File) {
        val tempZip = File(dir, AppConstants.CACHE_TEMP_ZIP_NAME)
        val meta = File(dir, AppConstants.CACHE_META_FILE)
        if (tempZip.exists()) tempZip.delete()
        if (meta.exists()) meta.delete()
    }

    private fun cleanupLegacyTempFiles(externalDir: File) {
        val legacyTmp = File(externalDir, ".samp_cache_download.tmp.zip")
        val legacyMeta = File(externalDir, ".samp_cache_download.meta")
        if (legacyTmp.exists()) legacyTmp.delete()
        if (legacyMeta.exists()) legacyMeta.delete()
    }

    private class CountingInputStream(input: InputStream) : FilterInputStream(input) {
        @Volatile
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val result = super.read()
            if (result != -1) bytesRead++
            return result
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) bytesRead += count
            return count
        }
    }

    companion object {
        @Volatile
        private var instance: CacheDownloadManager? = null

        fun getInstance(context: Context): CacheDownloadManager {
            return instance ?: synchronized(this) {
                instance ?: CacheDownloadManager(context.applicationContext).also { instance = it }
            }
        }

        private val CONTENT_RANGE_PATTERN = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
        private val CONTENT_RANGE_UNSATISFIABLE = Regex("""^bytes\s+\*/(\d+)$""", RegexOption.IGNORE_CASE)

        internal fun buildRemoteVersionToken(
            etag: String?,
            contentLength: Long,
            lastModified: String?
        ): String? {
            val cleanEtag = etag?.trim()?.ifEmpty { null }
            if (cleanEtag != null) {
                return "etag:$cleanEtag"
            }
            val cleanLastModified = lastModified?.trim()?.ifEmpty { null }
            if (contentLength > 0L || cleanLastModified != null) {
                return "len:$contentLength|lm:${cleanLastModified.orEmpty()}"
            }
            return null
        }

        private val REQUIRED_GAME_SUBDIRS = listOf("SAMP", "texdb", "models", "data", "audio")

        internal fun ensureGameDirectories(rootDir: File, cacheDir: File? = null) {
            if (!rootDir.exists()) {
                rootDir.mkdirs()
            }
            REQUIRED_GAME_SUBDIRS.forEach { subdir ->
                val dir = File(rootDir, subdir)
                if (!dir.exists()) {
                    dir.mkdirs()
                }
            }
            if (cacheDir != null && !cacheDir.exists()) {
                cacheDir.mkdirs()
            }
        }

        internal fun hasLocalGameFolders(rootDir: File): Boolean {
            if (!rootDir.isDirectory) return false
            val assetDirs = listOf("texdb", "data", "models", "audio")
            val hasAssetFiles = assetDirs.any { name ->
                val dir = File(rootDir, name)
                dir.isDirectory && (dir.listFiles()?.isNotEmpty() == true)
            }
            val sampDir = File(rootDir, "SAMP")
            val hasNonIniSampFiles = sampDir.isDirectory &&
                (sampDir.listFiles()?.any { !it.name.equals("settings.ini", ignoreCase = true) } == true)
            val marker = File(rootDir, AppConstants.CACHE_MARKER_FILE)
            return hasAssetFiles || hasNonIniSampFiles || (marker.exists() && marker.length() > 0L)
        }

        /**
         * Normalizes zip entry paths and strips a single top-level `files/` folder prefix
         * so directories such as `files/texdb/...` extract directly as `texdb/...`.
         */
        internal fun normalizeZipEntryPath(entryName: String): String {
            var path = entryName.replace('\\', '/').trim()
            while (path.startsWith("./")) {
                path = path.removePrefix("./")
            }
            path = path.trimStart('/')
            if (path == "files" || path == "files/") {
                return ""
            }
            if (path.startsWith("files/")) {
                path = path.removePrefix("files/")
            }
            return path.trimStart('/')
        }

        internal fun extractZipArchive(
            zipFile: File,
            destDir: File,
            checkActive: () -> Unit = {},
            onBytesProcessed: (Long) -> Unit = {}
        ): Int {
            val destCanonical = destDir.canonicalPath
            var extractedEntryCount = 0
            val countingStream = CountingInputStream(BufferedInputStream(FileInputStream(zipFile)))

            ZipInputStream(countingStream).use { zis ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    checkActive()
                    val entry = zis.nextEntry ?: break
                    val relativePath = normalizeZipEntryPath(entry.name)
                    if (relativePath.isEmpty()) {
                        zis.closeEntry()
                        continue
                    }

                    val outFile = File(destDir, relativePath)
                    val outCanonical = outFile.canonicalPath
                    if (!outCanonical.startsWith(destCanonical + File.separator)) {
                        throw SecurityException("Blocked unsafe zip entry: ${entry.name}")
                    }

                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                checkActive()
                                val count = zis.read(buffer)
                                if (count == -1) break
                                fos.write(buffer, 0, count)
                            }
                            fos.flush()
                        }
                    }
                    extractedEntryCount++
                    zis.closeEntry()
                    onBytesProcessed(countingStream.bytesRead)
                }
            }

            if (extractedEntryCount == 0) {
                throw IOException("Downloaded zip archive contained no files")
            }
            return extractedEntryCount
        }

        internal fun parseContentRange(header: String?): ContentRangeInfo? {
            if (header.isNullOrBlank()) return null
            val trimmed = header.trim()

            CONTENT_RANGE_PATTERN.matchEntire(trimmed)?.let { match ->
                val start = match.groupValues[1].toLongOrNull()
                val end = match.groupValues[2].toLongOrNull()
                val totalStr = match.groupValues[3]
                val total = if (totalStr == "*") null else totalStr.toLongOrNull()
                return ContentRangeInfo(start = start, end = end, total = total)
            }

            CONTENT_RANGE_UNSATISFIABLE.matchEntire(trimmed)?.let { match ->
                val total = match.groupValues[1].toLongOrNull()
                return ContentRangeInfo(start = null, end = null, total = total)
            }

            return null
        }

        internal fun writeMeta(metaFile: File, meta: DownloadMeta) {
            val props = Properties().apply {
                setProperty("url", meta.url)
                meta.versionToken?.let { setProperty("versionToken", it) }
                setProperty("totalBytes", meta.totalBytes.toString())
                meta.etag?.let { setProperty("etag", it) }
                meta.lastModified?.let { setProperty("lastModified", it) }
                setProperty("activeDownload", meta.activeDownload.toString())
            }
            FileOutputStream(metaFile).use { fos ->
                props.store(fos, "SMRP Cache Download Metadata")
            }
        }

        internal fun readMeta(metaFile: File): DownloadMeta? {
            if (!metaFile.exists()) return null
            return runCatching {
                val props = Properties()
                FileInputStream(metaFile).use { fis ->
                    props.load(fis)
                }
                val url = props.getProperty("url") ?: return null
                DownloadMeta(
                    url = url,
                    versionToken = props.getProperty("versionToken"),
                    totalBytes = props.getProperty("totalBytes")?.toLongOrNull() ?: -1L,
                    etag = props.getProperty("etag"),
                    lastModified = props.getProperty("lastModified"),
                    activeDownload = props.getProperty("activeDownload")?.toBoolean() ?: false
                )
            }.getOrNull()
        }
    }
}
