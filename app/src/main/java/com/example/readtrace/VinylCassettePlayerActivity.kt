package com.example.readtrace

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.MediaPlayer
import androidx.core.net.toUri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.readtrace.data.BookDatabaseHelper
import com.example.readtrace.model.AudioTrackItem
import com.example.readtrace.model.Book
import com.example.readtrace.model.MediaType
import com.example.readtrace.ui.common.runOnIo
import com.example.readtrace.ui.player.AudioFocusAndPreviewTimerController
import com.example.readtrace.ui.player.CloudPlaylistImportHelper
import com.example.readtrace.ui.player.CloudTrackPlaybackHelper
import com.example.readtrace.ui.player.LyricSyncController
import com.example.readtrace.ui.player.NeteasePreviewCoordinator
import com.example.readtrace.ui.player.PlayerTrackBinder
import com.example.readtrace.util.AudioReactiveAuroraEngine
import com.example.readtrace.util.FloatingBack
import com.example.readtrace.util.HapticFeedbackEngine
import com.example.readtrace.util.LyricEntry
import com.example.readtrace.util.NeteasePreviewHelper
import com.example.readtrace.util.SpatialAudioEngine
import com.example.readtrace.util.ViewAnimationHelper
import com.example.readtrace.widget.AudioVisualizerParticleView
import com.example.readtrace.widget.CassetteDeckView
import com.example.readtrace.widget.VinylTurntableView

/**
 * 3D 拟真黑胶唱机与磁带卡座播放页。
 *
 * 音频焦点/拔耳机/试听计时交由 [AudioFocusAndPreviewTimerController] 管理，
 * 云端曲目判定/封面/播放器创建与异步释放交由 [CloudTrackPlaybackHelper]，
 * 卡面渲染与会话归属交由 [PlayerTrackBinder]。
 */
class VinylCassettePlayerActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var databaseHelper: BookDatabaseHelper
    private lateinit var focusAndPreview: AudioFocusAndPreviewTimerController
    private var playlist = listOf<Book>()
    private var currentIndex = 0
    private var isPlaying = false
    private var isCassetteMode = false
    private var sessionStartTimeMs: Long = SystemClock.elapsedRealtime()

    private lateinit var particleBackgroundView: AudioVisualizerParticleView
    private lateinit var vinylTurntableView: VinylTurntableView
    private lateinit var cassetteDeckView: CassetteDeckView
    private lateinit var tvPlayerTitle: TextView
    private lateinit var tvPlayerSubtitle: TextView
    private lateinit var btnToggleMode: TextView
    private lateinit var tvQuoteLyrics: TextView
    private lateinit var tvTrackArtistInfo: TextView
    private lateinit var tvCurrentTime: TextView
    private lateinit var tvTotalTime: TextView
    private lateinit var playerSeekBar: SeekBar
    private lateinit var btnPlayPausePill: View
    private lateinit var tvPlayPauseLabel: TextView
    private lateinit var btnPrevTrack: ImageButton
    private lateinit var btnNextTrack: ImageButton
    private lateinit var btnOpenNetease: TextView
    private lateinit var btnCloudPlaylist: TextView

    private lateinit var lyricsContainer: FrameLayout
    private lateinit var rvLyrics: RecyclerView
    private lateinit var tvLyricsState: TextView
    private var isLyricsViewShowing = false
    private var currentLyrics: List<LyricEntry> = emptyList()
    private var currentLyricHighlightIndex = -1
    private var lyricsOpSeq = 0L

    private var cloudTracks: List<NeteasePreviewHelper.PlaylistTrack> = emptyList()
    private var cloudIndex = -1
    private var cloudPlaylistName: String? = null

    private var hudInitialPaddingTop = -1
    private var hudInitialPaddingBottom = -1
    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null

    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var currentAudioTracks: List<AudioTrackItem> = emptyList()
    private var currentAudioIndex = 0
    private var totalSecondsMs = 0L
    private var wasPlayingBeforeSeek = false

    private var cloudOpSeq = 0
    private var workOpSeq = 0
    private var playbackSeq = 0L
    private var localRetryCount = 0
    private var pendingLyricSeekMs: Long = -1L
    private var isPreparing = false
    private var preparingCloudTrack: NeteasePreviewHelper.PlaylistTrack? = null
    private var cloudRetryUsed = false
    private var isFetchingPreview = false

    private val prepareTimeoutRunnable = Runnable {
        if (!isPreparing) return@Runnable
        isPreparing = false
        val cloudTrack = preparingCloudTrack
        if (cloudTrack != null) {
            handleCloudPlaybackFailure(cloudTrack, "音源准备超时，正在重新取链…", cloudOpSeq)
            return@Runnable
        }
        val staleTrack = currentAudioTracks.getOrNull(currentAudioIndex)
        if (staleTrack != null && CloudTrackPlaybackHelper.isOnlineCachedTrack(staleTrack) && localRetryCount < 1) {
            localRetryCount++
            databaseHelper.deleteAudioTrack(staleTrack.id)
            releaseMediaPlayer()
            val work = playlist.getOrNull(currentIndex)
            if (work != null) {
                Toast.makeText(this, "直链已过期，正在重新取链…", Toast.LENGTH_SHORT).show()
                fetchNeteasePreview(work)
                return@Runnable
            }
        }
        localRetryCount = 0
        releaseMediaPlayer()
        isPlaying = false
        setPlayingUi(false)
        Toast.makeText(this, "音源准备超时，请点击重试", Toast.LENGTH_LONG).show()
    }

    private val playRunnable = object : Runnable {
        override fun run() {
            if (isPlaying && mediaPlayer != null) {
                updatePlaybackProgress()
                handler.postDelayed(this, 500L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeInstance = java.lang.ref.WeakReference(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContentView(R.layout.activity_vinyl_cassette_player)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = minimizeOrFinish()
            },
        )
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.vinylPlayerHudRoot)) { view, insets ->
            val systemBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            if (hudInitialPaddingTop < 0) {
                hudInitialPaddingTop = view.paddingTop
                hudInitialPaddingBottom = view.paddingBottom
            }
            view.setPadding(
                systemBars.left,
                hudInitialPaddingTop + systemBars.top,
                systemBars.right,
                hudInitialPaddingBottom + systemBars.bottom,
            )
            insets
        }

        databaseHelper = BookDatabaseHelper.getInstance(this)
        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        focusAndPreview = AudioFocusAndPreviewTimerController(
            context = this,
            audioManager = audioManager,
            handler = handler,
            isPlayingProvider = { isPlaying },
            onPauseForFocus = ::pausePlaybackForFocus,
            onResumeForFocus = ::resumePlaybackForFocus,
            onStopForFocusLoss = ::stopEngineForFocusLoss,
            onDuckVolumeChanged = { vol -> mediaPlayer?.setVolume(vol, vol) },
            currentTrackProvider = { currentAudioTracks.getOrNull(currentAudioIndex) },
            onPreviewLimitReached = { secs ->
                mediaPlayer?.runCatching { if (isPlaying) pause() }
                isPlaying = false
                setPlayingUi(false)
                Toast.makeText(this, "$secs 秒试听结束，唱针归位", Toast.LENGTH_SHORT).show()
            },
            onSeekPreviewToStart = { mediaPlayer?.seekTo(0) },
        )
        initViews()
        initSensors()
        loadPlaylist()
        setupListeners()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val bookId = intent.getLongExtra(EXTRA_BOOK_ID, -1L)
        if (bookId == -1L) return
        val allBooks = databaseHelper.getBooksForList()
        val newPlaylist = allBooks.filter { it.mediaType == MediaType.MUSIC }.ifEmpty { allBooks }
        val idx = newPlaylist.indexOfFirst { it.id == bookId }
        if (idx == -1) return
        cloudTracks = emptyList()
        cloudIndex = -1
        cloudRetryUsed = false
        playlist = newPlaylist
        currentIndex = idx
        renderCurrentTrack()
        switchWork(autoPlay = true)
        newPlaylist.getOrNull(idx)?.let {
            Toast.makeText(this, "正在播放: 《${it.title}》", Toast.LENGTH_SHORT).show()
        }
    }

    private fun initViews() {
        particleBackgroundView = findViewById(R.id.particleBackgroundView)
        vinylTurntableView = findViewById(R.id.vinylTurntableView)
        cassetteDeckView = findViewById(R.id.cassetteDeckView)
        tvPlayerTitle = findViewById(R.id.tvPlayerTitle)
        tvPlayerSubtitle = findViewById(R.id.tvPlayerSubtitle)
        btnToggleMode = findViewById(R.id.btnToggleMode)
        tvQuoteLyrics = findViewById(R.id.tvQuoteLyrics)
        tvTrackArtistInfo = findViewById(R.id.tvTrackArtistInfo)
        tvCurrentTime = findViewById(R.id.tvCurrentTime)
        tvTotalTime = findViewById(R.id.tvTotalTime)
        playerSeekBar = findViewById(R.id.playerSeekBar)
        btnPlayPausePill = findViewById(R.id.btnPlayPausePill)
        tvPlayPauseLabel = findViewById(R.id.tvPlayPauseLabel)
        btnPrevTrack = findViewById(R.id.btnPrevTrack)
        btnNextTrack = findViewById(R.id.btnNextTrack)
        btnOpenNetease = findViewById(R.id.btnOpenNetease)
        btnCloudPlaylist = findViewById(R.id.btnCloudPlaylist)
        lyricsContainer = findViewById(R.id.lyricsContainer)
        rvLyrics = findViewById(R.id.rvLyrics)
        tvLyricsState = findViewById(R.id.tvLyricsState)
        rvLyrics.layoutManager = LinearLayoutManager(this)
        FloatingBack.install(this) { minimizeOrFinish() }
    }

    private fun initSensors() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }

    private fun loadPlaylist(targetBookId: Long? = null, autoPlay: Boolean = false) {
        val initialBookId = targetBookId ?: intent.getLongExtra(EXTRA_BOOK_ID, -1L)
        val allBooks = databaseHelper.getBooksForList()
        playlist = allBooks.filter { it.mediaType == MediaType.MUSIC }.ifEmpty { allBooks }
        if (initialBookId != -1L) {
            playlist.indexOfFirst { it.id == initialBookId }.takeIf { it != -1 }?.let { currentIndex = it }
            renderCurrentTrack()
            switchWork(autoPlay = autoPlay || intent.hasExtra(EXTRA_BOOK_ID))
            intent.removeExtra(EXTRA_BOOK_ID)
        } else {
            renderCurrentTrack()
            if (autoPlay) switchWork(autoPlay = true) else fetchAndSyncLyrics()
        }
    }

    private fun renderCurrentTrack() {
        cloudTracks.getOrNull(cloudIndex)?.let { ct ->
            PlayerTrackBinder.renderCloudTrackMeta(
                track = ct,
                index = cloudIndex,
                total = cloudTracks.size,
                tvPlayerSubtitle = tvPlayerSubtitle,
                tvTrackArtistInfo = tvTrackArtistInfo,
                vinylTurntableView = vinylTurntableView,
                cassetteDeckView = cassetteDeckView,
            )
            return
        }
        val track = playlist.getOrNull(currentIndex) ?: return
        PlayerTrackBinder.renderLocalTrack(
            activity = this,
            databaseHelper = databaseHelper,
            track = track,
            isCassetteMode = isCassetteMode,
            tvPlayerTitle = tvPlayerTitle,
            tvPlayerSubtitle = tvPlayerSubtitle,
            tvQuoteLyrics = tvQuoteLyrics,
            tvTrackArtistInfo = tvTrackArtistInfo,
            vinylTurntableView = vinylTurntableView,
            cassetteDeckView = cassetteDeckView,
            isStillCurrent = { id -> playlist.getOrNull(currentIndex)?.id == id },
        )
    }

    private fun setupListeners() {
        val btnTrackList = findViewById<TextView>(R.id.btnTrackList)
        btnTrackList?.setOnClickListener {
            if (cloudTracks.isNotEmpty()) {
                CloudTrackPlaybackHelper.showCloudQueuePicker(supportFragmentManager, cloudTracks, cloudIndex) { which ->
                    cloudIndex = which
                    playCloudTrack()
                }
                return@setOnClickListener
            }
            PlayerTrackBinder.showLocalWorkPicker(
                activity = this,
                fragmentManager = supportFragmentManager,
                databaseHelper = databaseHelper,
                selectedWorkId = playlist.getOrNull(currentIndex)?.id,
            ) { allMusic, idx, _ ->
                val keepPlaying = isPlaying
                playlist = allMusic
                currentIndex = idx
                renderCurrentTrack()
                switchWork(keepPlaying)
            }
        }
        btnTrackList?.let { ViewAnimationHelper.attachSpringTouch(it) }

        vinylTurntableView.setOnClickListener { triggerHapticClick(); showLyricsView() }
        lyricsContainer.setOnClickListener { triggerHapticClick(); hideLyricsView() }
        tvLyricsState.setOnClickListener { triggerHapticClick(); hideLyricsView() }
        findViewById<View>(R.id.btnReturnVinylPill)?.setOnClickListener { triggerHapticClick(); hideLyricsView() }

        btnToggleMode.setOnClickListener {
            triggerHapticClick()
            hideLyricsView()
            isCassetteMode = !isCassetteMode
            if (isCassetteMode) {
                btnToggleMode.text = "切换黑胶"
                vinylTurntableView.visibility = View.GONE
                cassetteDeckView.visibility = View.VISIBLE
                cassetteDeckView.togglePlay(isPlaying)
            } else {
                btnToggleMode.text = "切换磁带"
                cassetteDeckView.visibility = View.GONE
                vinylTurntableView.visibility = View.VISIBLE
                vinylTurntableView.togglePlay(isPlaying)
            }
            renderCurrentTrack()
        }

        btnPlayPausePill.setOnClickListener { togglePlayState() }
        btnPrevTrack.setOnClickListener {
            triggerHapticClick()
            if (cloudTracks.isNotEmpty()) {
                cloudIndex = if (cloudIndex - 1 < 0) cloudTracks.size - 1 else cloudIndex - 1
                playCloudTrack()
                return@setOnClickListener
            }
            currentIndex = if (currentIndex - 1 < 0) playlist.size - 1 else currentIndex - 1
            renderCurrentTrack()
            switchWork(isPlaying)
        }
        btnNextTrack.setOnClickListener {
            triggerHapticClick()
            if (cloudTracks.isNotEmpty()) {
                cloudIndex = (cloudIndex + 1) % cloudTracks.size
                playCloudTrack()
                return@setOnClickListener
            }
            currentIndex = (currentIndex + 1) % playlist.size
            renderCurrentTrack()
            switchWork(isPlaying)
        }
        btnCloudPlaylist.setOnClickListener {
            triggerHapticClick()
            CloudPlaylistImportHelper.showCloudPlaylistPicker(
                activity = this,
                databaseHelper = databaseHelper,
                onPlayPlaylist = { pl ->
                    CloudTrackPlaybackHelper.loadAndShowCloudTrackList(
                        context = this,
                        fragmentManager = supportFragmentManager,
                        playlist = pl,
                        isAlive = { !isDestroyed },
                    ) { tracks, which ->
                        cloudTracks = tracks
                        cloudPlaylistName = pl.name
                        cloudIndex = which
                        playCloudTrack()
                    }
                },
                onImported = { targetBookId ->
                    cloudTracks = emptyList()
                    cloudIndex = -1
                    cloudRetryUsed = false
                    preparingCloudTrack = null
                    loadPlaylist(targetBookId = targetBookId, autoPlay = true)
                },
            )
        }
        btnOpenNetease.setOnClickListener { triggerHapticClick(); openInNeteaseMusic() }
        btnOpenNetease.setOnLongClickListener {
            triggerHapticClick()
            CloudPlaylistImportHelper.showVipBindingDialog(this)
            true
        }

        playerSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && totalSecondsMs > 0) {
                    tvCurrentTime.text = CloudTrackPlaybackHelper.formatMs((totalSecondsMs * progress / 100f).toLong())
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                if (isPreparing || mediaPlayer == null) return
                wasPlayingBeforeSeek = mediaPlayer?.isPlaying == true
                mediaPlayer?.pause()
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (isPreparing || mediaPlayer == null) return
                if (totalSecondsMs > 0) {
                    val targetMs = (totalSecondsMs * (seekBar?.progress ?: 0) / 100f).toLong()
                    mediaPlayer?.seekTo(targetMs.toInt())
                }
                if (wasPlayingBeforeSeek) mediaPlayer?.start()
            }
        })
    }

    private fun openInNeteaseMusic() {
        val track = playlist.getOrNull(currentIndex) ?: run {
            Toast.makeText(this, "暂无曲目可跳转", Toast.LENGTH_SHORT).show()
            return
        }
        val cleanTitle = track.title.replace(Regex("[（(].*?[)）]"), "").trim()
        val searchUrl = CloudTrackPlaybackHelper.buildNeteaseSearchUrl(track.title, track.author)
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, searchUrl.toUri())) }
            .onFailure { Toast.makeText(this, "无法打开网易云音乐，请手动搜索《$cleanTitle》", Toast.LENGTH_SHORT).show() }
    }

    private fun setPlayingUi(playing: Boolean) {
        isEnginePlaying = playing
        focusAndPreview.setNoisyReceiverActive(playing)
        if (playing) {
            tvPlayPauseLabel.text = "暂停聆听"
            if (!isCassetteMode) {
                HapticFeedbackEngine.needleDropCrackle(this)
                SpatialAudioEngine.playNeedleDrop(vinylTurntableView.gyroOffsetX)
            } else {
                HapticFeedbackEngine.cartridgeSnap(this)
                SpatialAudioEngine.playCartridgeSnap()
            }
            vinylTurntableView.togglePlay(true)
            cassetteDeckView.togglePlay(true)
            particleBackgroundView.setPlaying(true)
            AudioReactiveAuroraEngine.startAudioSync()
        } else {
            HapticFeedbackEngine.lightClick(this)
            tvPlayPauseLabel.text = "▸ 开始放唱"
            vinylTurntableView.togglePlay(false)
            cassetteDeckView.togglePlay(false)
            particleBackgroundView.setPlaying(false)
            AudioReactiveAuroraEngine.stopAudioSync()
        }
    }

    private fun togglePlayState() {
        if (isPreparing) {
            Toast.makeText(this, "音源缓冲中，请稍候…", Toast.LENGTH_SHORT).show()
            return
        }
        val mp = mediaPlayer
        if (mp != null) {
            val currentlyPlaying = runCatching { mp.isPlaying }.getOrDefault(false)
            isPlaying = if (currentlyPlaying) {
                runCatching { mp.pause() }
                focusAndPreview.pausePreviewTimer()
                cloudOpSeq++
                workOpSeq++
                playbackSeq++
                false
            } else {
                runCatching { mp.start() }
                focusAndPreview.requestAudioFocus()
                handler.post(playRunnable)
                focusAndPreview.resumePreviewTimerIfAny()
                true
            }
            setPlayingUi(isPlaying)
        } else if (cloudTracks.isNotEmpty()) {
            isPlaying = true
            playCloudTrack()
        } else {
            isPlaying = true
            startPlaybackOfCurrentWork(0)
        }
    }

    private fun startPlaybackOfCurrentWork(fromIndex: Int) {
        val work = playlist.getOrNull(currentIndex) ?: return
        val tracks = databaseHelper.getAudioTracks(work.id)
        if (tracks.isEmpty()) {
            fetchNeteasePreview(work)
            return
        }
        currentAudioTracks = tracks
        playAudioAt(fromIndex.coerceIn(0, tracks.lastIndex))
    }

    private fun switchWork(autoPlay: Boolean) {
        workOpSeq++
        cloudOpSeq++
        playbackSeq++
        localRetryCount = 0
        isFetchingPreview = false
        releaseMediaPlayer()
        currentAudioTracks = emptyList()
        currentAudioIndex = 0
        totalSecondsMs = 0L
        isPlaying = autoPlay
        setPlayingUi(false)
        tvPlayPauseLabel.text = if (autoPlay) "取曲中..." else "▸ 开始放唱"
        tvCurrentTime.text = CloudTrackPlaybackHelper.formatMs(0)
        tvTotalTime.text = CloudTrackPlaybackHelper.formatMs(0)
        playerSeekBar.progress = 0
        cassetteDeckView.progress = 0f
        if (autoPlay) startPlaybackOfCurrentWork(0)
        fetchAndSyncLyrics()
    }

    private fun fetchNeteasePreview(work: Book) {
        if (isFetchingPreview) return
        val seq = ++workOpSeq
        isFetchingPreview = true
        tvPlayPauseLabel.text = "取曲中..."
        NeteasePreviewCoordinator.fetchPreview(
            activity = this,
            work = work,
            seq = seq,
            isSeqCurrent = { it == workOpSeq },
            onFetchingChanged = { fetching -> isFetchingPreview = fetching },
            onPreviewFound = { targetWork, result -> applyFetchedPreview(targetWork, result) },
            onNotFound = {
                tvPlayPauseLabel.text = "▸ 开始放唱"
                isPlaying = false
                setPlayingUi(false)
            },
        )
    }

    private fun applyFetchedPreview(work: Book, result: NeteasePreviewHelper.PreviewResult) {
        if (playlist.getOrNull(currentIndex)?.id != work.id) {
            isFetchingPreview = false
            return
        }
        currentAudioTracks = NeteasePreviewCoordinator.persistPreviewTrack(
            databaseHelper = databaseHelper,
            work = work,
            result = result,
            isOnlineCachedTrack = CloudTrackPlaybackHelper::isOnlineCachedTrack,
        )
        isFetchingPreview = false
        isPlaying = true
        playAudioAt(currentAudioTracks.lastIndex)
    }

    private fun playCloudTrack() {
        val track = cloudTracks.getOrNull(cloudIndex) ?: run {
            Toast.makeText(this, "歌单曲目已失效，请重新选择", Toast.LENGTH_SHORT).show()
            return
        }
        val seq = ++cloudOpSeq
        tvQuoteLyrics.text = CloudTrackPlaybackHelper.pickPlaceholderLyric(track.name)
        vinylTurntableView.coverBitmap = CloudTrackPlaybackHelper.starfieldCoverBitmap(this)
        if (track.picUrl.isNotBlank()) {
            val requestTrackId = track.id
            NeteasePreviewHelper.fetchCoverBitmap(track.picUrl) { bmp ->
                if (isDestroyed || cloudTracks.getOrNull(cloudIndex)?.id != requestTrackId) return@fetchCoverBitmap
                vinylTurntableView.coverBitmap = bmp ?: CloudTrackPlaybackHelper.starfieldCoverBitmap(this)
            }
        }
        cloudRetryUsed = false
        releaseMediaPlayer()
        tvPlayPauseLabel.text = "取曲中..."
        PlayerTrackBinder.renderCloudTrackMeta(
            track = track,
            index = cloudIndex,
            total = cloudTracks.size,
            tvPlayerSubtitle = tvPlayerSubtitle,
            tvTrackArtistInfo = tvTrackArtistInfo,
            vinylTurntableView = vinylTurntableView,
            cassetteDeckView = cassetteDeckView,
        )
        fetchAndSyncLyrics()
        NeteasePreviewHelper.fetchTrackStreamUrl(this, track) { url ->
            if (isDestroyed || seq != cloudOpSeq) return@fetchTrackStreamUrl
            if (url.isNullOrBlank()) {
                Toast.makeText(this, "《${track.name}》暂无可播放源", Toast.LENGTH_SHORT).show()
                tvPlayPauseLabel.text = "▸ 开始放唱"
                setPlayingUi(false)
                return@fetchTrackStreamUrl
            }
            playCloudUrl(url, track, seq)
        }
    }

    private fun playCloudUrl(url: String, track: NeteasePreviewHelper.PlaylistTrack, seq: Int) {
        releaseMediaPlayer()
        if (seq != cloudOpSeq) return
        val playSeq = ++playbackSeq
        if (!focusAndPreview.requestAudioFocus()) {
            Toast.makeText(this, "未能获取音频焦点，可能有其他应用正在播放", Toast.LENGTH_SHORT).show()
        }
        val headers = NeteasePreviewHelper.buildPlaybackHeaders(this)
        val player = CloudTrackPlaybackHelper.createMusicMediaPlayer()
        val dataSourceOk = runCatching { player.setDataSource(this, url.toUri(), headers) }.isSuccess
        if (!dataSourceOk) {
            runOnIo({ runCatching { player.release() } })
            handleCloudPlaybackFailure(track, "播放源无法访问，已尝试重新取链", seq)
            return
        }
        isPreparing = true
        preparingCloudTrack = track
        handler.removeCallbacks(prepareTimeoutRunnable)
        handler.postDelayed(prepareTimeoutRunnable, PREPARE_TIMEOUT_MS)
        player.setOnPreparedListener { mp ->
            if (seq != cloudOpSeq || playSeq != playbackSeq || mediaPlayer !== player) {
                CloudTrackPlaybackHelper.releaseMediaPlayerAsync(mp)
                return@setOnPreparedListener
            }
            isPreparing = false
            preparingCloudTrack = null
            handler.removeCallbacks(prepareTimeoutRunnable)
            totalSecondsMs = mp.duration.toLong()
            updatePlaybackProgress()
            isPlaying = true
            if (pendingLyricSeekMs >= 0L) {
                val target = pendingLyricSeekMs.coerceIn(0L, totalSecondsMs.coerceAtLeast(1L)).toInt()
                pendingLyricSeekMs = -1L
                mp.seekTo(target)
            }
            mp.start()
            setPlayingUi(true)
            handler.post(playRunnable)
        }
        player.setOnCompletionListener {
            if (seq != cloudOpSeq || playSeq != playbackSeq || mediaPlayer !== player) return@setOnCompletionListener
            if (cloudTracks.isNotEmpty()) {
                cloudIndex = (cloudIndex + 1) % cloudTracks.size
                playCloudTrack()
            } else {
                playNextAuto()
            }
        }
        player.setOnInfoListener { _, what, _ ->
            when (what) {
                MediaPlayer.MEDIA_INFO_BUFFERING_START -> tvPlayPauseLabel.text = "缓冲中..."
                MediaPlayer.MEDIA_INFO_BUFFERING_END -> if (isPlaying) tvPlayPauseLabel.text = "暂停聆听"
            }
            false
        }
        player.setOnBufferingUpdateListener { _, percent -> if (isPreparing) tvPlayPauseLabel.text = "缓冲中 $percent%" }
        player.setOnErrorListener { _, what, extra ->
            if (seq != cloudOpSeq || playSeq != playbackSeq || mediaPlayer !== player) return@setOnErrorListener true
            releaseMediaPlayer()
            handleCloudPlaybackFailure(track, "播放出错 (code $what/$extra)，正在尝试恢复…", seq)
            true
        }
        mediaPlayer = player
        player.prepareAsync()
        tvPlayPauseLabel.text = "缓冲中..."
    }

    private fun playAudioAt(index: Int) {
        val track = currentAudioTracks.getOrNull(index) ?: return
        currentAudioIndex = index
        releaseMediaPlayer()
        val playSeq = ++playbackSeq
        if (!focusAndPreview.requestAudioFocus()) {
            Toast.makeText(this, "未能获取音频焦点，可能有其他应用正在播放", Toast.LENGTH_SHORT).show()
        }
        val player = CloudTrackPlaybackHelper.createMusicMediaPlayer()
        val dataSourceOk = runCatching {
            if (track.fileUri.startsWith("http")) {
                player.setDataSource(this, track.fileUri.toUri(), NeteasePreviewHelper.buildPlaybackHeaders(this))
            } else {
                player.setDataSource(this, track.fileUri.toUri())
            }
        }.isSuccess
        if (!dataSourceOk) {
            runOnIo({ runCatching { player.release() } })
            if (playSeq == playbackSeq) handleLocalPlaybackFailure(track, "音源无法访问，正在尝试重新获取…")
            return
        }
        player.setOnPreparedListener { mp ->
            if (playSeq != playbackSeq || mediaPlayer !== player) {
                CloudTrackPlaybackHelper.releaseMediaPlayerAsync(mp)
                return@setOnPreparedListener
            }
            isPreparing = false
            handler.removeCallbacks(prepareTimeoutRunnable)
            totalSecondsMs = mp.duration.toLong()
            if (track.durationMs <= 0) databaseHelper.updateAudioTrackDuration(track.id, totalSecondsMs)
            updatePlaybackProgress()
            if (isPlaying) {
                if (pendingLyricSeekMs >= 0L) {
                    val target = pendingLyricSeekMs.coerceIn(0L, totalSecondsMs.coerceAtLeast(1L)).toInt()
                    pendingLyricSeekMs = -1L
                    mp.seekTo(target)
                }
                mp.start()
                setPlayingUi(true)
                handler.post(playRunnable)
                if (CloudTrackPlaybackHelper.isNeteasePreviewTrack(track)) {
                    focusAndPreview.startPreviewTimer(track, resetElapsed = true)
                }
            } else {
                setPlayingUi(false)
            }
        }
        player.setOnCompletionListener {
            if (playSeq != playbackSeq || mediaPlayer !== player) return@setOnCompletionListener
            playNextAuto()
        }
        player.setOnErrorListener { _, what, extra ->
            if (playSeq != playbackSeq || mediaPlayer !== player) return@setOnErrorListener true
            releaseMediaPlayer()
            handleLocalPlaybackFailure(track, "音源准备异常 (code $what/$extra)，正在自动重试…")
            true
        }
        mediaPlayer = player
        isPreparing = true
        handler.removeCallbacks(prepareTimeoutRunnable)
        handler.postDelayed(prepareTimeoutRunnable, PREPARE_TIMEOUT_MS)
        player.prepareAsync()
        tvPlayPauseLabel.text = "缓冲中..."
        isPlaying = true
        tvTrackArtistInfo.text = "—— 正在播放 ${index + 1}/${currentAudioTracks.size} · ${track.title}"
    }

    private fun handleLocalPlaybackFailure(track: AudioTrackItem, toastMsg: String) {
        releaseMediaPlayer()
        isPlaying = false
        setPlayingUi(false)
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
        if (CloudTrackPlaybackHelper.isOnlineCachedTrack(track) && localRetryCount < 1) {
            localRetryCount++
            databaseHelper.deleteAudioTrack(track.id)
            playlist.getOrNull(currentIndex)?.let { work ->
                isPlaying = true
                fetchNeteasePreview(work)
            }
        } else {
            localRetryCount = 0
            tvPlayPauseLabel.text = "▸ 开始放唱"
        }
    }

    private fun playNextAuto() {
        if (playlist.isEmpty()) return
        currentIndex = (currentIndex + 1) % playlist.size
        renderCurrentTrack()
        startPlaybackOfCurrentWork(0)
    }

    private fun pausePlaybackForFocus() {
        if (isPreparing) {
            stopEngineForFocusLoss()
            return
        }
        val mp = mediaPlayer ?: return
        if (mp.isPlaying) mp.pause()
        isPlaying = false
        focusAndPreview.pausePreviewTimer()
        cloudOpSeq++
        workOpSeq++
        setPlayingUi(false)
    }

    private fun resumePlaybackForFocus() {
        val mp = mediaPlayer ?: return
        mp.setVolume(1f, 1f)
        mp.start()
        isPlaying = true
        setPlayingUi(true)
        handler.post(playRunnable)
        focusAndPreview.resumePreviewTimerIfAny()
    }

    private fun stopEngineForFocusLoss() {
        cloudOpSeq++
        workOpSeq++
        releaseMediaPlayer()
        isPlaying = false
        setPlayingUi(false)
        tvPlayPauseLabel.text = "▸ 开始放唱"
        updatePlaybackProgress()
    }

    private fun releaseMediaPlayer() {
        playbackSeq++
        val oldPlayer = mediaPlayer
        mediaPlayer = null
        CloudTrackPlaybackHelper.releaseMediaPlayerAsync(oldPlayer)
        isPreparing = false
        preparingCloudTrack = null
        totalSecondsMs = 0L
        wasPlayingBeforeSeek = false
        handler.removeCallbacks(playRunnable)
        handler.removeCallbacks(prepareTimeoutRunnable)
        focusAndPreview.resetPreviewTimer()
    }

    private fun handleCloudPlaybackFailure(
        track: NeteasePreviewHelper.PlaylistTrack,
        toastMsg: String?,
        seq: Int,
    ) {
        if (seq != cloudOpSeq) return
        releaseMediaPlayer()
        isPlaying = false
        setPlayingUi(false)
        toastMsg?.let { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
        if (!cloudRetryUsed) {
            cloudRetryUsed = true
            tvPlayPauseLabel.text = "重新取链..."
            NeteasePreviewHelper.fetchTrackStreamUrl(this, track) { url ->
                if (isDestroyed || seq != cloudOpSeq) return@fetchTrackStreamUrl
                if (url.isNullOrBlank()) tvPlayPauseLabel.text = "▸ 开始放唱" else playCloudUrl(url, track, seq)
            }
        } else {
            cloudRetryUsed = false
            tvPlayPauseLabel.text = "▸ 开始放唱"
        }
    }

    private fun updatePlaybackProgress() {
        val curMs = (mediaPlayer?.currentPosition ?: 0).toLong()
        val totalMs = if (totalSecondsMs > 0) totalSecondsMs else 1L
        tvCurrentTime.text = CloudTrackPlaybackHelper.formatMs(curMs)
        tvTotalTime.text = CloudTrackPlaybackHelper.formatMs(totalMs)
        val prog = (curMs * 100f / totalMs).toInt().coerceIn(0, 100)
        playerSeekBar.progress = prog
        cassetteDeckView.progress = prog / 100f
        syncLyricsHighlight(curMs)
    }

    private fun triggerHapticClick() = HapticFeedbackEngine.lightClick(this)

    private fun showLyricsView() {
        if (isCassetteMode) return
        isLyricsViewShowing = true
        vinylTurntableView.visibility = View.GONE
        lyricsContainer.visibility = View.VISIBLE
        if (currentLyrics.isEmpty()) {
            fetchAndSyncLyrics()
        } else {
            tvLyricsState.visibility = View.GONE
            rvLyrics.visibility = View.VISIBLE
            if (currentLyricHighlightIndex in currentLyrics.indices) {
                val lm = rvLyrics.layoutManager as? LinearLayoutManager
                val offset = (rvLyrics.height / 2).coerceAtLeast(100) - 40
                lm?.scrollToPositionWithOffset(currentLyricHighlightIndex, offset)
            }
        }
    }

    private fun hideLyricsView() {
        isLyricsViewShowing = false
        lyricsContainer.visibility = View.GONE
        if (!isCassetteMode) vinylTurntableView.visibility = View.VISIBLE
    }

    private fun fetchAndSyncLyrics() {
        val op = ++lyricsOpSeq
        currentLyrics = emptyList()
        currentLyricHighlightIndex = -1
        rvLyrics.adapter = null
        rvLyrics.visibility = View.GONE
        tvLyricsState.visibility = View.VISIBLE
        tvLyricsState.text = "正在同步云端原声歌词..."
        val cloudTrack = cloudTracks.getOrNull(cloudIndex)
        val localTrack = playlist.getOrNull(currentIndex)
        LyricSyncController.fetchLyrics(
            activity = this,
            cloudTrackId = cloudTrack?.id,
            cloudTrackName = cloudTrack?.name,
            sourceType = localTrack?.sourceType,
            sourceId = localTrack?.sourceId,
            localTitle = localTrack?.title,
            localAuthor = localTrack?.author,
            isStillActive = { lyricsOpSeq == op },
            onLoaded = { lrcText, displayTitle -> handleLoadedLyric(lrcText, displayTitle, op) },
        )
    }

    private fun handleLoadedLyric(lrcText: String?, trackTitle: String, op: Long) {
        if (lyricsOpSeq != op || isDestroyed) return
        currentLyrics = LyricSyncController.applyLoadedLyric(
            lrcText = lrcText,
            trackTitle = trackTitle,
            fallbackQuote = playlist.getOrNull(currentIndex)?.shortComment,
            rvLyrics = rvLyrics,
            tvLyricsState = tvLyricsState,
            onLineClick = { entry, position -> seekToLyric(entry, position) },
        )
        if (currentLyrics.isNotEmpty()) syncLyricsHighlight((mediaPlayer?.currentPosition ?: 0).toLong())
    }

    private fun seekToLyric(entry: LyricEntry, index: Int) {
        triggerHapticClick()
        if (isPreparing) {
            Toast.makeText(this, "音源缓冲中，请稍候…", Toast.LENGTH_SHORT).show()
            return
        }
        val mp = mediaPlayer
        if (mp != null) {
            runCatching {
                val targetMs = if (totalSecondsMs > 0) entry.timeMs.coerceIn(0L, totalSecondsMs).toInt()
                else entry.timeMs.coerceAtLeast(0L).toInt()
                mp.seekTo(targetMs)
                if (!mp.isPlaying) {
                    mp.start()
                    focusAndPreview.requestAudioFocus()
                    handler.post(playRunnable)
                    focusAndPreview.resumePreviewTimerIfAny()
                    isPlaying = true
                    setPlayingUi(true)
                }
                if (totalSecondsMs > 0) {
                    playerSeekBar.progress = ((targetMs.toFloat() / totalSecondsMs) * 100).toInt().coerceIn(0, 100)
                    tvCurrentTime.text = CloudTrackPlaybackHelper.formatMs(targetMs.toLong())
                }
                Toast.makeText(this, "定位至 ${CloudTrackPlaybackHelper.formatMs(entry.timeMs)}", Toast.LENGTH_SHORT).show()
            }.onFailure { android.util.Log.w("VinylCassettePlayer", "歌词跳转失败", it) }
        } else {
            pendingLyricSeekMs = entry.timeMs
            isPlaying = true
            if (cloudTracks.isNotEmpty()) playCloudTrack() else startPlaybackOfCurrentWork(0)
            Toast.makeText(this, "起播并定位至 ${CloudTrackPlaybackHelper.formatMs(entry.timeMs)}", Toast.LENGTH_SHORT).show()
        }
        val oldIdx = currentLyricHighlightIndex
        currentLyricHighlightIndex = index
        LyricSyncController.updateHighlight(currentLyrics, oldIdx, index, rvLyrics, tvQuoteLyrics, shouldScroll = true)
    }

    private fun syncLyricsHighlight(currentPosMs: Long) {
        if (currentLyrics.isEmpty()) return
        val targetIndex = LyricSyncController.findActiveLyricIndex(currentLyrics, currentPosMs)
        if (targetIndex != currentLyricHighlightIndex && targetIndex >= 0) {
            val oldIdx = currentLyricHighlightIndex
            currentLyricHighlightIndex = targetIndex
            LyricSyncController.updateHighlight(currentLyrics, oldIdx, targetIndex, rvLyrics, tvQuoteLyrics, isLyricsViewShowing)
        }
    }

    override fun onResume() {
        super.onResume()
        rotationSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onPause() {
        super.onPause()
        sensorManager?.unregisterListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        val elapsedMinutes = ((SystemClock.elapsedRealtime() - sessionStartTimeMs) / 60000L).toInt()
        PlayerTrackBinder.recordListeningSessionIfEligible(
            databaseHelper = databaseHelper,
            elapsedMinutes = elapsedMinutes,
            cloudTrack = cloudTracks.getOrNull(cloudIndex),
            localBook = playlist.getOrNull(currentIndex),
        )
        // 统一释放顺序：传感器 → 播放/超时定时器 → 播放器 → 试听定时器/广播/音频焦点
        sensorManager?.unregisterListener(this)
        handler.removeCallbacks(playRunnable)
        handler.removeCallbacks(prepareTimeoutRunnable)
        releaseMediaPlayer()
        focusAndPreview.release()
        isEnginePlaying = false
        if (activeInstance?.get() === this) activeInstance = null
    }

    private fun minimizeOrFinish() {
        if (isPlaying || mediaPlayer != null || cloudTracks.isNotEmpty()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        } else {
            finish()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        runCatching {
            if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                val rotMatrix = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                val orientation = FloatArray(3)
                SensorManager.getOrientation(rotMatrix, orientation)
                vinylTurntableView.gyroOffsetX = (Math.toDegrees(orientation[2].toDouble()).toFloat() / 45f).coerceIn(-1f, 1f)
                vinylTurntableView.gyroOffsetY = (Math.toDegrees(orientation[1].toDouble()).toFloat() / 45f).coerceIn(-1f, 1f)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    companion object {
        const val EXTRA_BOOK_ID = "extra_book_id"
        const val PREVIEW_LIMIT_MS = CloudTrackPlaybackHelper.PREVIEW_LIMIT_MS
        const val PREPARE_TIMEOUT_MS = 15_000L
        const val PREVIEW_LIMIT_VIP_MS = CloudTrackPlaybackHelper.PREVIEW_LIMIT_VIP_MS

        var isEnginePlaying = false
            private set

        private var activeInstance: java.lang.ref.WeakReference<VinylCassettePlayerActivity>? = null

        fun stopPlaybackFromFloat() {
            val instance = activeInstance?.get()
            if (instance != null && !instance.isFinishing && !instance.isDestroyed) {
                instance.runOnUiThread {
                    instance.cloudOpSeq++
                    instance.workOpSeq++
                    instance.isPlaying = false
                    instance.releaseMediaPlayer()
                    instance.focusAndPreview.abandonAudioFocus()
                    instance.handler.removeCallbacks(instance.playRunnable)
                    instance.setPlayingUi(false)
                }
            } else {
                isEnginePlaying = false
            }
        }

        fun createIntent(context: Context, bookId: Long): Intent =
            Intent(context, VinylCassettePlayerActivity::class.java).apply {
                putExtra(EXTRA_BOOK_ID, bookId)
            }
    }
}
