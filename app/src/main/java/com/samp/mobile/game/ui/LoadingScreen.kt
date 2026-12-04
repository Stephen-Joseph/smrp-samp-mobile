package com.samp.mobile.game.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.app.Activity
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import coil.ImageLoader
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.Disposable
import coil.request.ImageRequest
import com.smrp.launcher.R
import com.smrp.launcher.config.AppConstants
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Full-screen video/GIF game loading overlay rendered above the GTASA SurfaceView.
 *
 * TODO: place your loading_bg.mp4 in res/raw/ (or fallback loading_bg.gif in res/drawable/).
 */
class LoadingScreen @JvmOverloads constructor(
    private val activity: Activity,
    private val preferGifFallback: Boolean = false
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val rootView: View = activity.layoutInflater.inflate(R.layout.loadingscreen, null)
    private val videoView: TextureView = rootView.findViewById(R.id.loadingVideoView)
    private val gifView: ImageView = rootView.findViewById(R.id.loadingGifView)
    private val statusText: TextView = rootView.findViewById(R.id.loadingStatusText)
    private val percentText: TextView = rootView.findViewById(R.id.loadingPercentText)
    private val progressBar: ProgressBar = rootView.findViewById(R.id.loadingProgressBar)

    private val serverEndpoint = "${AppConstants.SERVER_IP}:${AppConstants.SERVER_PORT}"

    private var mediaPlayer: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var isPlayerPrepared = false
    private var videoWidth = 0
    private var videoHeight = 0

    private var gifLoader: ImageLoader? = null
    private var gifDisposable: Disposable? = null

    private var startElapsedMs = SystemClock.elapsedRealtime()
    private var minPercentFloor = INITIAL_PERCENT
    private var currentPercent = INITIAL_PERCENT
    private var explicitStatusOverride: String? = null
    private var progressAnimator: ObjectAnimator? = null

    private var isPaused = false
    private var isHiding = false
    private var isDestroyed = false

    private val videoLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        applyCenterCropTransform(videoView.width, videoView.height)
    }

    private val stageTicker = object : Runnable {
        override fun run() {
            if (isHiding || isPaused || isDestroyed) return
            val elapsed = (SystemClock.elapsedRealtime() - startElapsedMs).coerceAtLeast(0L)
            val targetPercent = maxOf(minPercentFloor, progressForElapsedMs(elapsed))
            if (targetPercent > minPercentFloor) {
                explicitStatusOverride = null
            }
            val status = explicitStatusOverride ?: statusForProgress(targetPercent, serverEndpoint)
            applyProgressUi(targetPercent, status, animateDurationMs = STAGE_ANIMATION_MS)
            if (targetPercent < MAX_PRE_READY_PROGRESS) {
                mainHandler.postDelayed(this, TICK_INTERVAL_MS)
            }
        }
    }

    init {
        activity.addContentView(
            rootView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        applyProgressUi(
            INITIAL_PERCENT,
            statusForProgress(INITIAL_PERCENT, serverEndpoint),
            animateDurationMs = 0L
        )
        startBackgroundMedia()
        startStageTicker()
    }

    /**
     * Advances the progress floor and status message at known engine startup milestones.
     */
    fun updateStage(percent: Int, status: String) {
        if (!isMainThread()) {
            mainHandler.post { updateStage(percent, status) }
            return
        }
        if (isHiding || isDestroyed) return
        val clamped = percent.coerceIn(minPercentFloor, MAX_PRE_READY_PROGRESS)
        minPercentFloor = clamped
        explicitStatusOverride = status
        applyProgressUi(clamped, status, animateDurationMs = STAGE_ANIMATION_MS)
    }

    /**
     * Pauses video playback and progress ticking when the hosting Activity pauses.
     */
    fun onPause() {
        if (isDestroyed) return
        isPaused = true
        mainHandler.removeCallbacks(stageTicker)
        try {
            if (mediaPlayer?.isPlaying == true) {
                mediaPlayer?.pause()
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Unable to pause MediaPlayer cleanly", e)
        }
    }

    /**
     * Resumes video playback and progress ticking when the hosting Activity returns.
     */
    fun onResume() {
        if (isDestroyed || isHiding) return
        isPaused = false
        try {
            if (isPlayerPrepared && mediaPlayer?.isPlaying == false) {
                mediaPlayer?.start()
            }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Unable to resume MediaPlayer cleanly", e)
        }
        startStageTicker()
    }

    /**
     * Completes progress to 100%, fades out over 300ms, and releases media resources.
     */
    fun hide() {
        if (!isMainThread()) {
            mainHandler.post { hide() }
            return
        }
        if (isHiding || isDestroyed) return
        isHiding = true
        mainHandler.removeCallbacks(stageTicker)
        rootView.isClickable = false
        rootView.isFocusable = false

        applyProgressUi(READY_PERCENT, READY_STATUS, animateDurationMs = 120L)

        rootView.postOnAnimation {
            if (isDestroyed) {
                releaseAndDetach()
                return@postOnAnimation
            }
            rootView.animate().cancel()
            rootView.animate()
                .alpha(0f)
                .setDuration(FADE_OUT_DURATION_MS)
                .setInterpolator(DecelerateInterpolator())
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        releaseAndDetach()
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        releaseAndDetach()
                    }
                })
                .start()
        }
    }

    /**
     * Immediately releases all video/GIF decoders and callbacks when the Activity finishes.
     */
    fun onDestroy() {
        if (isDestroyed) return
        isDestroyed = true
        rootView.animate().cancel()
        releaseAndDetach()
    }

    private fun startStageTicker() {
        mainHandler.removeCallbacks(stageTicker)
        if (!isPaused && !isHiding && !isDestroyed) {
            mainHandler.postDelayed(stageTicker, TICK_INTERVAL_MS)
        }
    }

    private fun startBackgroundMedia() {
        // TODO: place your loading_bg.mp4 in res/raw/ (or fallback loading_bg.gif in res/drawable/)
        val videoResId = activity.resources.getIdentifier(MEDIA_RES_NAME, "raw", activity.packageName)
        val gifResId = activity.resources.getIdentifier(MEDIA_RES_NAME, "drawable", activity.packageName)

        if (!preferGifFallback && videoResId != 0) {
            setupVideoBackground(videoResId, gifResId)
        } else if (gifResId != 0) {
            loadGifBackground(gifResId)
        } else {
            Log.i(
                TAG,
                "No loading_bg.mp4 (res/raw) or loading_bg.gif (res/drawable) found; using dark gradient overlay."
            )
        }
    }

    private fun setupVideoBackground(videoResId: Int, fallbackGifResId: Int) {
        gifView.visibility = View.GONE
        videoView.visibility = View.VISIBLE
        videoView.addOnLayoutChangeListener(videoLayoutListener)
        videoView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int
            ) {
                prepareMediaPlayer(surfaceTexture, videoResId, fallbackGifResId)
            }

            override fun onSurfaceTextureSizeChanged(
                surfaceTexture: SurfaceTexture,
                width: Int,
                height: Int
            ) {
                applyCenterCropTransform(width, height)
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                releaseVideoPlayer()
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }

        if (videoView.isAvailable) {
            videoView.surfaceTexture?.let { texture ->
                prepareMediaPlayer(texture, videoResId, fallbackGifResId)
            }
        }
    }

    private fun prepareMediaPlayer(
        surfaceTexture: SurfaceTexture,
        videoResId: Int,
        fallbackGifResId: Int
    ) {
        if (isDestroyed || isHiding) return
        releaseVideoPlayer()

        val surface = Surface(surfaceTexture)
        videoSurface = surface
        val player = MediaPlayer()
        mediaPlayer = player
        isPlayerPrepared = false

        try {
            val afd = activity.resources.openRawResourceFd(videoResId)
            try {
                player.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            } finally {
                afd.close()
            }
            player.setSurface(surface)
            player.setVolume(0f, 0f)
            player.isLooping = true
            player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
            player.setOnVideoSizeChangedListener { _, vw, vh ->
                videoWidth = vw
                videoHeight = vh
                applyCenterCropTransform(videoView.width, videoView.height)
            }
            player.setOnPreparedListener { mp ->
                if (isDestroyed || isHiding) {
                    releaseVideoPlayer()
                    return@setOnPreparedListener
                }
                isPlayerPrepared = true
                videoWidth = mp.videoWidth
                videoHeight = mp.videoHeight
                applyCenterCropTransform(videoView.width, videoView.height)
                if (!isPaused) {
                    mp.start()
                }
            }
            player.setOnErrorListener { _, what, extra ->
                Log.w(TAG, "MediaPlayer error ($what, $extra); switching to fallback if available.")
                releaseVideoPlayer()
                videoView.visibility = View.GONE
                if (fallbackGifResId != 0 && !isDestroyed && !isHiding) {
                    loadGifBackground(fallbackGifResId)
                }
                true
            }
            player.prepareAsync()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to initialize video background; falling back if available.", t)
            releaseVideoPlayer()
            videoView.visibility = View.GONE
            if (fallbackGifResId != 0 && !isDestroyed && !isHiding) {
                loadGifBackground(fallbackGifResId)
            }
        }
    }

    private fun loadGifBackground(gifResId: Int) {
        if (isDestroyed || isHiding) return
        videoView.visibility = View.GONE
        gifView.visibility = View.VISIBLE

        val loader = gifLoader ?: ImageLoader.Builder(activity)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
            .also { gifLoader = it }

        gifDisposable?.dispose()
        val request = ImageRequest.Builder(activity)
            .data(gifResId)
            .crossfade(false)
            .target(gifView)
            .build()
        gifDisposable = loader.enqueue(request)
    }

    private fun applyCenterCropTransform(viewWidth: Int, viewHeight: Int) {
        val (scaleX, scaleY) = computeCenterCropScales(
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            videoWidth = videoWidth,
            videoHeight = videoHeight
        ) ?: return

        val matrix = Matrix().apply {
            setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
        }
        videoView.setTransform(matrix)
    }

    private fun applyProgressUi(targetPercent: Int, status: String, animateDurationMs: Long) {
        val clamped = targetPercent.coerceIn(0, READY_PERCENT)
        currentPercent = clamped
        statusText.text = status
        percentText.text = "$clamped%"

        val targetScaled = clamped * PROGRESS_SCALE
        progressAnimator?.cancel()
        if (animateDurationMs <= 0L) {
            progressBar.progress = targetScaled
        } else {
            progressAnimator = ObjectAnimator.ofInt(
                progressBar,
                "progress",
                progressBar.progress,
                targetScaled
            ).apply {
                duration = animateDurationMs
                interpolator = DecelerateInterpolator()
                start()
            }
        }
    }

    private fun releaseVideoPlayer() {
        isPlayerPrepared = false
        mediaPlayer?.let { player ->
            try {
                if (player.isPlaying) {
                    player.stop()
                }
            } catch (_: IllegalStateException) {
            }
            try {
                player.reset()
            } catch (_: IllegalStateException) {
            }
            player.release()
        }
        mediaPlayer = null
        videoSurface?.release()
        videoSurface = null
    }

    private fun releaseAndDetach() {
        mainHandler.removeCallbacks(stageTicker)
        progressAnimator?.cancel()
        progressAnimator = null

        videoView.removeOnLayoutChangeListener(videoLayoutListener)
        videoView.surfaceTextureListener = null
        releaseVideoPlayer()

        gifDisposable?.dispose()
        gifDisposable = null
        gifView.setImageDrawable(null)
        gifLoader?.shutdown()
        gifLoader = null

        rootView.visibility = View.GONE
        (rootView.parent as? ViewGroup)?.removeView(rootView)
    }

    private fun isMainThread(): Boolean = Looper.myLooper() == Looper.getMainLooper()

    companion object {
        private const val TAG = "LoadingScreen"
        private const val MEDIA_RES_NAME = "loading_bg"
        private const val INITIAL_PERCENT = 5
        const val MAX_PRE_READY_PROGRESS = 95
        const val READY_PERCENT = 100
        private const val PROGRESS_SCALE = 10
        private const val TICK_INTERVAL_MS = 250L
        private const val STAGE_ANIMATION_MS = 220L
        const val FADE_OUT_DURATION_MS = 300L
        private const val READY_STATUS = "Ready! Launching game..."

        internal fun progressForElapsedMs(elapsedMs: Long): Int {
            if (elapsedMs <= 0L) return INITIAL_PERCENT
            val progress = MAX_PRE_READY_PROGRESS * (1.0 - exp(-elapsedMs / 4500.0))
            return progress.roundToInt().coerceIn(INITIAL_PERCENT, MAX_PRE_READY_PROGRESS)
        }

        internal fun statusForProgress(percent: Int, serverEndpoint: String): String = when {
            percent < 30 -> "Loading game assets..."
            percent < 65 -> "Initializing SA-MP libraries..."
            percent < READY_PERCENT -> "Connecting to $serverEndpoint..."
            else -> READY_STATUS
        }

        internal fun computeCenterCropScales(
            viewWidth: Int,
            viewHeight: Int,
            videoWidth: Int,
            videoHeight: Int
        ): Pair<Float, Float>? {
            if (viewWidth <= 0 || viewHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) {
                return null
            }
            val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
            val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()
            return if (viewRatio > videoRatio) {
                1f to (viewRatio / videoRatio)
            } else {
                (videoRatio / viewRatio) to 1f
            }
        }
    }
}
