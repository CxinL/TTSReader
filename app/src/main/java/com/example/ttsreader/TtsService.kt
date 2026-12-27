package com.example.ttsreader

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

class TtsService : Service(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var activeUtteranceId: String? = null

    private lateinit var windowManager: WindowManager

    private var floatView: View? = null
    private var floatParams: WindowManager.LayoutParams? = null
    private var tvCurrent: StrokeTextView? = null
    private var tvNext: StrokeTextView? = null
    private var tvNext2: StrokeTextView? = null
    private var tvNext3: StrokeTextView? = null
    private var tvNext4: StrokeTextView? = null
    private var isFloating = false

    private var controlBarView: LinearLayout? = null
    private var controlBarParams: WindowManager.LayoutParams? = null
    private var cbPrev: TextView? = null
    private var cbPlay: TextView? = null
    private var cbNext: TextView? = null
    private var cbExpandCollapse: TextView? = null
    private var cbLock: TextView? = null

    private var lockView: View? = null
    private var lockParams: WindowManager.LayoutParams? = null

    private var collapsedView: View? = null
    private var collapsedParams: WindowManager.LayoutParams? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val NOTIFY_ID = 1001
    private val CHANNEL_ID = "tts_service"

    private var audioFocusRequest: AudioFocusRequest? = null
    private var resumedOnFocusGain = false

    private val focusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                if (AppState.isPlaying && !AppState.isPaused) {
                    resumedOnFocusGain = false
                    pauseInternal(fromFocus = true)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (AppState.isPlaying && !AppState.isPaused) {
                    resumedOnFocusGain = true
                    pauseInternal(fromFocus = true)
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (resumedOnFocusGain) {
                    resumedOnFocusGain = false
                    resumeInternal(fromFocus = true)
                }
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (AppState.isPlaying) {
                    pauseInternal(fromFocus = true)
                }
            }
        }
    }

    private val timerRunnable = Runnable {
        if (AppState.timerEndAt > 0) {
            AppState.timerEndAt = 0L
            AppState.timerMinutes = 0
            pauseInternal()
            showToast("定时结束，已暂停朗读")
            notifyState()
        }
    }

    private val notifyTicker = object : Runnable {
        override fun run() {
            updateNotification()
            mainHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppState.serviceRunning = true
        Prefs.loadSettings(applicationContext)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        tts = TextToSpeech(this, this)
        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            isTtsReady = true
            AppState.isTtsReady = true
            val enginePkg = tts?.defaultEngine?.takeIf { it.isNotBlank() }
                ?: Settings.Secure.getString(contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)
                ?: ""
            AppState.ttsEngineLabel = getEngineLabel(enginePkg)

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            tts?.setAudioAttributes(attrs)
            val langRes = tts?.setLanguage(Locale.CHINESE)
            if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.setLanguage(Locale.getDefault())
            }
            tts?.setSpeechRate(AppState.speed.coerceIn(0.5f, 5.0f))
            tts?.setPitch(AppState.pitch.coerceIn(0.5f, 1.5f))
            tts?.setOnUtteranceProgressListener(utteranceListener)
            notifyState()
        } else {
            isTtsReady = false
            AppState.isTtsReady = false
            AppState.ttsEngineLabel = "初始化失败"
            showToast("TTS 初始化失败：请把 MultiTTS 设为系统默认引擎")
            notifyState()
        }
    }

    private fun getEngineLabel(pkg: String): String {
        if (pkg.isBlank()) return "未设置"
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            "${packageManager.getApplicationLabel(info)}"
        } catch (_: Exception) {
            pkg
        }
    }

    private val utteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            mainHandler.post {
                AppState.isPlaying = true
                AppState.isPaused = false
                updatePlayButtons()
                updateNotification()
            }
        }

        override fun onDone(utteranceId: String?) {
            mainHandler.post {
                if (utteranceId != null && utteranceId != activeUtteranceId) return@post
                activeUtteranceId = null
                advanceSentence()
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            handleUtteranceError(utteranceId)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            handleUtteranceError(utteranceId)
        }

        private fun handleUtteranceError(utteranceId: String?) {
            mainHandler.post {
                if (utteranceId != null && utteranceId != activeUtteranceId) return@post
                activeUtteranceId = null
                advanceSentence()
            }
        }

        override fun onStop(utteranceId: String?, interrupted: Boolean) {
            if (utteranceId != null && utteranceId == activeUtteranceId && interrupted) {
                activeUtteranceId = null
            }
        }
    }

    private fun advanceSentence() {
        val ch = AppState.currentChapter()
        if (ch == null) {
            AppState.isPlaying = false
            AppState.isPaused = false
            notifyState()
            return
        }
        if (AppState.sentenceIndex + 1 < ch.sentences.size) {
            AppState.sentenceIndex++
            saveProgress()
            speakCurrent()
        } else if (AppState.chapterIndex + 1 < AppState.chapters.size) {
            AppState.chapterIndex++
            AppState.sentenceIndex = 0
            saveProgress()
            speakCurrent()
        } else {
            AppState.isPlaying = false
            AppState.isPaused = false
            activeUtteranceId = null
            saveProgress()
            updatePlayButtons()
            showToast("全书朗读完成")
            notifyState()
        }
    }

    private fun currentUtteranceId(): String =
        "utt_${AppState.chapterIndex}_${AppState.sentenceIndex}"

    private fun speakCurrent() {
        if (!isTtsReady) {
            showToast("TTS 尚未就绪，请检查 MultiTTS 默认引擎设置")
            return
        }
        val cur = AppState.currentSentence()
        if (cur.isBlank()) {
            advanceSentence()
            return
        }
        if (!requestAudioFocus()) {
            showToast("暂时无法获取音频焦点")
            return
        }
        tts?.setSpeechRate(AppState.speed.coerceIn(0.5f, 5.0f))
        tts?.setPitch(AppState.pitch.coerceIn(0.5f, 1.5f))
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val id = currentUtteranceId()
        activeUtteranceId = id
        AppState.isPlaying = true
        AppState.isPaused = false
        val result = tts?.speak(cur, TextToSpeech.QUEUE_FLUSH, params, id)
        if (result == TextToSpeech.ERROR) {
            activeUtteranceId = null
            showToast("朗读调用失败，请检查 MultiTTS 配置")
            notifyState()
        } else {
            notifyState()
        }
    }

    private fun pauseInternal(fromFocus: Boolean = false) {
        activeUtteranceId = null
        tts?.stop()
        AppState.isPlaying = false
        AppState.isPaused = true
        saveProgress()
        if (!fromFocus) {
            resumedOnFocusGain = false
            abandonFocus()
        }
        updatePlayButtons()
        notifyState()
    }

    private fun resumeInternal(fromFocus: Boolean = false) {
        if (AppState.chapters.isEmpty()) {
            val uri = AppState.bookUri ?: Prefs.getLastUri(this)
            if (!uri.isNullOrBlank()) {
                loadBookFromUri(Uri.parse(uri), autoPlay = true, startCh = -1, startSent = -1)
            } else {
                showToast("请先在 App 中选择 TXT 小说")
            }
            return
        }
        if (!fromFocus && !requestAudioFocus()) {
            showToast("暂时无法获取音频焦点")
            return
        }
        AppState.isPaused = false
        speakCurrent()
    }

    private fun togglePlayPause() {
        if (AppState.isPlaying) {
            pauseInternal()
        } else if (AppState.chapters.isEmpty()) {
            val uri = AppState.bookUri ?: Prefs.getLastUri(this)
            if (!uri.isNullOrBlank()) {
                loadBookFromUri(Uri.parse(uri), autoPlay = true, startCh = -1, startSent = -1)
            } else {
                showToast("请先在 App 中选择 TXT 小说")
            }
        } else {
            resumeInternal()
        }
    }

    private fun requestAudioFocus(): Boolean {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        audioFocusRequest = req
        return (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        audioFocusRequest?.let {
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                .abandonAudioFocusRequest(it)
        }
        audioFocusRequest = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundWithNotification()
        when (intent?.action) {
            ACTION_LOAD_URI -> {
                val uriStr = intent.getStringExtra("uri")
                val autoPlay = intent.getBooleanExtra("autoPlay", true)
                val startCh = intent.getIntExtra("chapter", -1)
                val startSent = intent.getIntExtra("sentence", -1)
                if (!uriStr.isNullOrBlank()) {
                    loadBookFromUri(Uri.parse(uriStr), autoPlay, startCh, startSent)
                }
            }
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_PAUSE -> if (AppState.isPlaying) pauseInternal()
            ACTION_RESUME -> resumeInternal()
            ACTION_STOP -> stopEverything()
            ACTION_PREV_SENTENCE -> prevSentence()
            ACTION_NEXT_SENTENCE -> nextSentence()
            ACTION_PREV_CHAPTER -> prevChapter()
            ACTION_NEXT_CHAPTER -> nextChapter()
            ACTION_SEEK_SENTENCE -> seekSentence(intent.getIntExtra("index", 0))
            ACTION_TOGGLE_FLOAT -> {
                if (AppState.floatVisible || isFloating || AppState.floatCollapsed) {
                    hideFloat()
                    AppState.floatVisible = false
                    AppState.floatCollapsed = false
                    Prefs.saveSettings(this)
                } else {
                    if (AppState.floatCollapsed) {
                        showCollapsedButton()
                    } else {
                        showFloat()
                    }
                    AppState.floatVisible = true
                    Prefs.saveSettings(this)
                }
                notifyState()
            }
            ACTION_COLLAPSE_FLOAT -> collapseFloat()
            ACTION_EXPAND_FLOAT -> expandFloat()
            ACTION_TOGGLE_LOCK -> toggleLock()
            ACTION_UNLOCK_FLOAT -> if (AppState.floatLocked) toggleLock()
            ACTION_CYCLE_LINES -> cycleLineCount()
            ACTION_CYCLE_THEME -> cycleFloatTheme()
            ACTION_CYCLE_TIMER -> cycleTimer()
            ACTION_UPDATE_FLOAT_SETTINGS -> applyFloatStyle()
            ACTION_UPDATE_TTS_PARAMS -> {
                tts?.setSpeechRate(AppState.speed.coerceIn(0.5f, 5.0f))
                tts?.setPitch(AppState.pitch.coerceIn(0.5f, 1.5f))
                if (AppState.isPlaying) {
                    activeUtteranceId = null
                    tts?.stop()
                    speakCurrent()
                }
            }
            ACTION_SET_TIMER -> setTimer(intent.getIntExtra("minutes", 0))
            ACTION_REINIT_TTS -> reinitTts()
            ACTION_RESET_FLOAT_POS -> resetFloatPos()
        }
        return START_STICKY
    }

    private fun cycleTimer() {
        val next = when (AppState.timerMinutes) {
            0 -> 15
            15 -> 30
            30 -> 45
            45 -> 60
            else -> 0
        }
        setTimer(next)
    }

    private fun stopEverything() {
        activeUtteranceId = null
        tts?.stop()
        AppState.isPlaying = false
        AppState.isPaused = false
        saveProgress()
        hideAllFloatingWindows()
        AppState.floatVisible = false
        AppState.floatCollapsed = false
        AppState.floatLocked = false
        Prefs.saveSettings(this)
        abandonFocus()
        resumedOnFocusGain = false
        mainHandler.removeCallbacks(timerRunnable)
        AppState.timerEndAt = 0L
        AppState.timerMinutes = 0
        notifyState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun reinitTts() {
        isTtsReady = false
        AppState.isTtsReady = false
        activeUtteranceId = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        tts = TextToSpeech(this, this)
        notifyState()
    }

    private fun setTimer(minutes: Int) {
        mainHandler.removeCallbacks(timerRunnable)
        AppState.timerMinutes = minutes.coerceAtLeast(0)
        if (AppState.timerMinutes <= 0) {
            AppState.timerEndAt = 0L
            showToast("已关闭定时关闭")
        } else {
            val ms = AppState.timerMinutes * 60_000L
            AppState.timerEndAt = System.currentTimeMillis() + ms
            mainHandler.postDelayed(timerRunnable, ms)
            showToast("将在 ${AppState.timerMinutes} 分钟后暂停朗读")
        }
        updateTimerText()
        notifyState()
    }

    private fun updateTimerText() {
        val rv = RemoteViews(packageName, R.layout.notification_controls)
        val end = AppState.timerEndAt
        val text = if (end > System.currentTimeMillis()) {
            val totalSec = ((end - System.currentTimeMillis()) / 1000).toInt()
            val m = totalSec / 60
            val s = totalSec % 60
            String.format(Locale.US, "%02d:%02d", m, s)
        } else {
            "定时"
        }
        rv.setTextViewText(R.id.notifTimer, text)
    }

    private fun startForegroundWithNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "朗读服务",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFY_ID, notification)
        }
        mainHandler.removeCallbacks(notifyTicker)
        mainHandler.postDelayed(notifyTicker, 1000)
    }

    private fun buildNotification(): Notification {
        val title = AppState.bookTitle
        val chapterTitle = AppState.currentChapter()?.title ?: ""
        val contentTitle = if (chapterTitle.isNotBlank()) "$title · $chapterTitle" else title

        val rv = RemoteViews(packageName, R.layout.notification_controls)
        rv.setTextViewText(R.id.notifTitle, contentTitle)
        rv.setTextViewText(R.id.notifPlay, if (AppState.isPlaying) "⏸" else "▶")

        val end = AppState.timerEndAt
        val timerText = if (end > System.currentTimeMillis()) {
            val totalSec = ((end - System.currentTimeMillis()) / 1000).toInt()
            val m = totalSec / 60
            val s = totalSec % 60
            String.format(Locale.US, "%02d:%02d", m, s)
        } else {
            "定时"
        }
        rv.setTextViewText(R.id.notifTimer, timerText)
        rv.setTextViewText(R.id.notifLines, "${AppState.lineCount}行")
        rv.setTextViewText(
            R.id.notifTheme,
            AppState.floatThemes.getOrElse(AppState.floatThemeIndex) { AppState.floatThemes[0] }.name.take(1)
        )
        rv.setTextViewText(
            R.id.notifToggleFloat,
            if (AppState.floatVisible || AppState.floatCollapsed) "隐藏悬浮窗" else "显示悬浮窗"
        )

        rv.setOnClickPendingIntent(R.id.notifPlay, servicePendingIntent(ACTION_PLAY_PAUSE, 1))
        rv.setOnClickPendingIntent(R.id.notifTimer, servicePendingIntent(ACTION_CYCLE_TIMER, 2))
        rv.setOnClickPendingIntent(R.id.notifLines, servicePendingIntent(ACTION_CYCLE_LINES, 3))
        rv.setOnClickPendingIntent(R.id.notifTheme, servicePendingIntent(ACTION_CYCLE_THEME, 4))
        rv.setOnClickPendingIntent(R.id.notifToggleFloat, servicePendingIntent(ACTION_TOGGLE_FLOAT, 5))

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tts_notify)
            .setCustomContentView(rv)
            .setCustomBigContentView(rv)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(activityPendingIntent())
            .build()
    }

    private fun servicePendingIntent(action: String, reqCode: Int): PendingIntent {
        val i = Intent(this, TtsService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            reqCode,
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun activityPendingIntent(): PendingIntent {
        val i = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFY_ID, buildNotification())
    }

    private fun loadBookFromUri(
        uri: Uri,
        autoPlay: Boolean,
        startCh: Int = -1,
        startSent: Int = -1
    ) {
        AppState.isParsing = true
        AppState.isPlaying = false
        AppState.isPaused = false
        activeUtteranceId = null
        tts?.stop()
        notifyState()

        val uriStr = uri.toString()
        ioExecutor.execute {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("无法打开文件")
                val text = BookParser.decodeBytes(bytes)
                val title = queryBookTitle(uri)
                val parsed = BookParser.parseChapters(text)

                val saved = if (startCh >= 0) {
                    Pair(startCh, startSent.coerceAtLeast(0))
                } else {
                    Prefs.getProgress(applicationContext, uriStr)
                }

                val chIdx = saved.first.coerceIn(0, (parsed.size - 1).coerceAtLeast(0))
                val sentenceCount = parsed.getOrNull(chIdx)?.sentences?.size ?: 1
                val sIdx = saved.second.coerceIn(0, (sentenceCount - 1).coerceAtLeast(0))

                mainHandler.post {
                    if (parsed.isEmpty()) {
                        AppState.isParsing = false
                        showToast("文件内容为空或无法读取")
                        notifyState()
                        return@post
                    }
                    AppState.bookUri = uriStr
                    AppState.bookTitle = title
                    AppState.chapters = parsed
                    AppState.chapterIndex = chIdx
                    AppState.sentenceIndex = sIdx
                    AppState.isParsing = false

                    BookStore.addOrUpdate(applicationContext, uriStr, title)
                    saveProgress(uriStr, title)

                    if (autoPlay) {
                        if (Settings.canDrawOverlays(this) && !isFloating && !AppState.floatCollapsed) {
                            showFloat()
                        }
                        speakCurrent()
                    } else {
                        notifyState()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    AppState.isParsing = false
                    showToast("读取失败：${e.message ?: "未知错误"}")
                    notifyState()
                }
            }
        }
    }

    private fun queryBookTitle(uri: Uri): String {
        var name = ""
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = c.getString(idx) ?: ""
                }
            }
        } catch (_: Exception) {
        }
        if (name.isBlank()) name = uri.lastPathSegment ?: "未知小说"
        return name.substringBeforeLast('.').ifBlank { "未知小说" }
    }

    private fun saveProgress(uri: String? = AppState.bookUri, title: String? = AppState.bookTitle) {
        Prefs.saveProgress(
            applicationContext,
            uri,
            title,
            AppState.chapterIndex,
            AppState.sentenceIndex
        )
        if (uri != null) {
            BookStore.updateProgress(
                applicationContext,
                uri,
                AppState.chapterIndex,
                AppState.sentenceIndex
            )
        }
    }

    private fun prevSentence() {
        if (AppState.chapters.isEmpty()) {
            showToast("请先加载小说")
            return
        }
        val ch = AppState.currentChapter() ?: return
        if (AppState.sentenceIndex > 0) {
            AppState.sentenceIndex--
        } else if (AppState.chapterIndex > 0) {
            AppState.chapterIndex--
            AppState.sentenceIndex = (AppState.chapters[AppState.chapterIndex].sentences.size - 1).coerceAtLeast(0)
        } else {
            showToast("已经是第一句")
            return
        }
        afterManualJump()
    }

    private fun nextSentence() {
        if (AppState.chapters.isEmpty()) {
            showToast("请先加载小说")
            return
        }
        val ch = AppState.currentChapter() ?: return
        if (AppState.sentenceIndex + 1 < ch.sentences.size) {
            AppState.sentenceIndex++
        } else if (AppState.chapterIndex + 1 < AppState.chapters.size) {
            AppState.chapterIndex++
            AppState.sentenceIndex = 0
        } else {
            showToast("已经是最后一句")
            return
        }
        afterManualJump()
    }

    private fun prevChapter() {
        if (AppState.chapters.isEmpty()) {
            showToast("请先加载小说")
            return
        }
        if (AppState.chapterIndex > 0) {
            AppState.chapterIndex--
            AppState.sentenceIndex = 0
            afterManualJump()
        } else {
            showToast("已经是第一章")
        }
    }

    private fun nextChapter() {
        if (AppState.chapters.isEmpty()) {
            showToast("请先加载小说")
            return
        }
        if (AppState.chapterIndex + 1 < AppState.chapters.size) {
            AppState.chapterIndex++
            AppState.sentenceIndex = 0
            afterManualJump()
        } else {
            showToast("已经是最后一章")
        }
    }

    private fun seekSentence(index: Int) {
        val ch = AppState.currentChapter() ?: return
        if (ch.sentences.isEmpty()) return
        AppState.sentenceIndex = index.coerceIn(0, ch.sentences.size - 1)
        afterManualJump()
    }

    private fun afterManualJump() {
        saveProgress()
        if (AppState.isPlaying) {
            activeUtteranceId = null
            tts?.stop()
            speakCurrent()
        } else {
            AppState.isPaused = true
            updateFloatContent()
            updateNotification()
            notifyState()
        }
    }

    private fun notifyState() {
        updateFloatContent()
        updateNotification()
        val i = Intent(AppState.ACTION_STATE_CHANGED)
        i.setPackage(packageName)
        sendBroadcast(i)
    }

    private fun applyStroke(view: StrokeTextView?, strokePx: Float, strokeColor: Int) {
        if (view == null) return
        if (AppState.strokeEnabled) {
            view.strokeWidthPx = strokePx
            view.strokeColor = strokeColor
        } else {
            view.strokeWidthPx = 0f
        }
    }

    private fun strokeColorForTheme(): Int {
        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        return if (theme.lightText) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun maxDisplayChars(): Int {
        if (!AppState.autoFitChars) return 40
        val widthDp = AppState.floatWidthDp.coerceIn(160, 1600)
        val fontSp = AppState.floatFontSize.coerceIn(12, 28)
        val perLine = (widthDp / (fontSp * 0.95f)).toInt().coerceAtLeast(8)
        return (perLine * 3).coerceIn(20, 300)
    }

    private fun splitForDisplay(text: String, maxChars: Int): List<String> {
        val s = text.trim()
        if (s.isEmpty()) return emptyList()
        if (s.length <= maxChars) return listOf(s)
        val out = ArrayList<String>()
        var start = 0
        val puncts = charArrayOf('，', ',', '、', '；', ';', '。', '！', '？', '!', '?', ' ')
        while (start < s.length) {
            var end = minOf(start + maxChars, s.length)
            if (end < s.length) {
                val lastPunct = s.lastIndexOfAny(puncts, end - 1)
                if (lastPunct > start + maxChars / 3) {
                    end = lastPunct + 1
                }
            }
            val piece = s.substring(start, end).trim()
            if (piece.isNotEmpty()) out.add(piece)
            start = end
        }
        return out
    }

    private fun updateFloatContent() {
        val lines = AppState.lineCount.coerceIn(1, 5)
        val showPrev = AppState.showPrevLine && lines >= 2
        val maxChars = maxDisplayChars()

        val prevRaw = if (showPrev) AppState.prevSentence() else ""
        val usePrevRow = showPrev && prevRaw.isNotBlank()

        val curRaw = AppState.sentenceAtOffset(0)
        val s1Raw = AppState.sentenceAtOffset(1)
        val s2Raw = AppState.sentenceAtOffset(2)
        val s3Raw = AppState.sentenceAtOffset(3)
        val s4Raw = AppState.sentenceAtOffset(4)

        val curList = splitForDisplay(curRaw, maxChars)
        val curText = curList.firstOrNull() ?: curRaw

        val nextText = if (curList.size > 1) curList[1] else splitForDisplay(s1Raw, maxChars).firstOrNull() ?: s1Raw
        val next2Text = if (curList.size > 2) curList[2] else splitForDisplay(s2Raw, maxChars).firstOrNull() ?: s2Raw
        val next3Text = splitForDisplay(s3Raw, maxChars).firstOrNull() ?: s3Raw
        val next4Text = splitForDisplay(s4Raw, maxChars).firstOrNull() ?: s4Raw

        val prevText = splitForDisplay(prevRaw, maxChars).lastOrNull() ?: prevRaw

        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        val baseSize = AppState.floatFontSize.coerceIn(12, 28)
        val strokeBasePx = dpF(AppState.strokeWidthDp.coerceIn(1, 6))
        val strokeColor = strokeColorForTheme()

        mainHandler.post {
            if (usePrevRow) {
                tvCurrent?.text = prevText
                tvCurrent?.textSize = (baseSize - 3).coerceAtLeast(10).toFloat()
                tvCurrent?.setTextColor(theme.textNext)
                tvCurrent?.maxLines = 2
                applyStroke(tvCurrent, strokeBasePx * 0.6f, strokeColor)

                if (lines >= 2) {
                    tvNext?.visibility = View.VISIBLE
                    tvNext?.text = if (curText.isBlank()) "等待朗读…" else curText
                    tvNext?.textSize = baseSize.toFloat()
                    tvNext?.setTextColor(theme.textCurrent)
                    tvNext?.maxLines = 3
                    applyStroke(tvNext, strokeBasePx, strokeColor)
                } else {
                    tvNext?.visibility = View.GONE
                }

                if (lines >= 3 && nextText.isNotBlank()) {
                    tvNext2?.visibility = View.VISIBLE
                    tvNext2?.text = nextText
                    tvNext2?.textSize = (baseSize - 2).coerceAtLeast(10).toFloat()
                    tvNext2?.setTextColor(theme.textNext)
                    tvNext2?.maxLines = 2
                    applyStroke(tvNext2, strokeBasePx * 0.6f, strokeColor)
                } else {
                    tvNext2?.visibility = View.GONE
                }

                if (lines >= 4 && next2Text.isNotBlank()) {
                    tvNext3?.visibility = View.VISIBLE
                    tvNext3?.text = next2Text
                    tvNext3?.textSize = (baseSize - 4).coerceAtLeast(9).toFloat()
                    tvNext3?.setTextColor(theme.textNext2)
                    tvNext3?.maxLines = 2
                    applyStroke(tvNext3, strokeBasePx * 0.4f, strokeColor)
                } else {
                    tvNext3?.visibility = View.GONE
                }

                if (lines >= 5 && next3Text.isNotBlank()) {
                    tvNext4?.visibility = View.VISIBLE
                    tvNext4?.text = next3Text
                    tvNext4?.textSize = (baseSize - 5).coerceAtLeast(9).toFloat()
                    tvNext4?.setTextColor(theme.textNext2)
                    tvNext4?.maxLines = 2
                    applyStroke(tvNext4, strokeBasePx * 0.4f, strokeColor)
                } else {
                    tvNext4?.visibility = View.GONE
                }
            } else {
                tvCurrent?.text = if (curText.isBlank()) "等待朗读…" else curText
                tvCurrent?.textSize = baseSize.toFloat()
                tvCurrent?.setTextColor(theme.textCurrent)
                tvCurrent?.maxLines = 3
                applyStroke(tvCurrent, strokeBasePx, strokeColor)

                if (lines >= 2 && nextText.isNotBlank()) {
                    tvNext?.visibility = View.VISIBLE
                    tvNext?.text = nextText
                    tvNext?.textSize = (baseSize - 2).coerceAtLeast(10).toFloat()
                    tvNext?.setTextColor(theme.textNext)
                    tvNext?.maxLines = 2
                    applyStroke(tvNext, strokeBasePx * 0.6f, strokeColor)
                } else {
                    tvNext?.visibility = View.GONE
                }

                if (lines >= 3 && next2Text.isNotBlank()) {
                    tvNext2?.visibility = View.VISIBLE
                    tvNext2?.text = next2Text
                    tvNext2?.textSize = (baseSize - 4).coerceAtLeast(9).toFloat()
                    tvNext2?.setTextColor(theme.textNext2)
                    tvNext2?.maxLines = 2
                    applyStroke(tvNext2, strokeBasePx * 0.4f, strokeColor)
                } else {
                    tvNext2?.visibility = View.GONE
                }

                if (lines >= 4 && next3Text.isNotBlank()) {
                    tvNext3?.visibility = View.VISIBLE
                    tvNext3?.text = next3Text
                    tvNext3?.textSize = (baseSize - 5).coerceAtLeast(9).toFloat()
                    tvNext3?.setTextColor(theme.textNext2)
                    tvNext3?.maxLines = 2
                    applyStroke(tvNext3, strokeBasePx * 0.4f, strokeColor)
                } else {
                    tvNext3?.visibility = View.GONE
                }

                if (lines >= 5 && next4Text.isNotBlank()) {
                    tvNext4?.visibility = View.VISIBLE
                    tvNext4?.text = next4Text
                    tvNext4?.textSize = (baseSize - 6).coerceAtLeast(8).toFloat()
                    tvNext4?.setTextColor(theme.textNext2)
                    tvNext4?.maxLines = 2
                    applyStroke(tvNext4, strokeBasePx * 0.4f, strokeColor)
                } else {
                    tvNext4?.visibility = View.GONE
                }
            }

            updateExpandCollapseButton()
            if (isFloating) {
                floatView?.post {
                    positionControlBar()
                    positionLockHandle()
                }
            }
        }
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun clampWidthPx(widthDp: Int, screenPx: Int): Int {
        val target = dp(widthDp.coerceIn(160, 1600))
        return target.coerceAtMost(screenPx).coerceAtLeast(dp(100))
    }

    private fun showFloat() {
        if (floatView != null) return
        if (!Settings.canDrawOverlays(this)) {
            showToast("请先授予悬浮窗权限")
            return
        }
        AppState.floatCollapsed = false
        AppState.floatVisible = true
        val view = LayoutInflater.from(this).inflate(R.layout.floating_window, null)
        floatView = view

        view.findViewById<View>(R.id.floatControls)?.visibility = View.GONE

        tvCurrent = view.findViewById<View>(R.id.tvCurrent) as StrokeTextView
        tvNext = view.findViewById<View>(R.id.tvNext) as StrokeTextView
        tvNext2 = view.findViewById<View>(R.id.tvNext2) as StrokeTextView
        tvNext3 = view.findViewById<View>(R.id.tvNext3) as StrokeTextView
        tvNext4 = view.findViewById<View>(R.id.tvNext4) as StrokeTextView

        val sz = screenSize()
        val widthPx = clampWidthPx(AppState.floatWidthDp, sz.x)
        var initX = AppState.floatX
        var initY = AppState.floatY
        if (initX < 0 || initX > sz.x) initX = (sz.x - widthPx - dp(12)).coerceAtLeast(dp(8))
        if (initY < 0 || initY > sz.y) initY = (sz.y / 4).coerceAtLeast(dp(48))

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (AppState.floatLocked) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }

        val params = WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initX
            y = initY
        }
        floatParams = params
        isFloating = true

        view.setOnTouchListener(object : View.OnTouchListener {
            private var downRawX = 0f
            private var downRawY = 0f
            private var startX = 0
            private var startY = 0
            private var moved = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                if (AppState.floatLocked) return false
                val p = floatParams ?: return false
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startX = p.x
                        startY = p.y
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - downRawX).toInt()
                        val dy = (event.rawY - downRawY).toInt()
                        if (abs(dx) > dp(4) || abs(dy) > dp(4)) moved = true
                        if (moved) {
                            val screen = screenSize()
                            val w = v.width.coerceAtLeast(dp(100))
                            val h = v.height.coerceAtLeast(dp(40))
                            p.x = (startX + dx).coerceIn(
                                0,
                                (screen.x - w).coerceAtLeast(0)
                            )
                            p.y = (startY + dy).coerceIn(
                                dp(8),
                                (screen.y - h - dp(48)).coerceAtLeast(dp(8))
                            )
                            try {
                                windowManager.updateViewLayout(v, p)
                            } catch (_: Exception) {
                            }
                            positionControlBar()
                            positionLockHandle()
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP,
                    MotionEvent.ACTION_CANCEL -> {
                        if (moved) snapToEdge()
                        return true
                    }
                }
                return false
            }
        })

        windowManager.addView(view, params)
        applyFloatStyle()

        if (AppState.floatLocked) {
            showLockHandle()
        } else {
            showControlBar()
        }

        view.post {
            val screen = screenSize()
            val w = view.width.coerceAtLeast(widthPx)
            val h = view.height.coerceAtLeast(dp(40))
            if (params.x + w > screen.x) {
                params.x = (screen.x - w).coerceAtLeast(0)
            }
            if (params.y + h > screen.y - dp(48)) {
                params.y = (screen.y - h - dp(48)).coerceAtLeast(dp(48))
            }
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
            saveFloatPosition()
            positionControlBar()
            positionLockHandle()
        }
    }

    private fun applyFloatStyle() {
        val view = floatView ?: return
        val params = floatParams ?: return
        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        val alpha = AppState.floatAlphaPercent.coerceIn(20, 100) * 255 / 100
        val bgColor = ((theme.bgColor and 0x00FFFFFF) or (alpha shl 24))
        val radius = dp(AppState.floatCornerRadiusDp.coerceIn(0, 32)).toFloat()
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(bgColor)
            setStroke(dp(1), 0x44FFFFFF)
        }
        view.background = bg

        val screen = screenSize()
        val newWidthPx = clampWidthPx(AppState.floatWidthDp, screen.x)
        params.width = newWidthPx
        params.height = WindowManager.LayoutParams.WRAP_CONTENT

        if (params.x + newWidthPx > screen.x) {
            params.x = (screen.x - newWidthPx).coerceAtLeast(0)
        }
        saveFloatPosition()

        updateControlBarStyle()
        updateFloatContent()

        if (isFloating) {
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
        view.post {
            positionControlBar()
            positionLockHandle()
        }
    }

    private fun makeControlButton(text: String, widthDp: Int = 40): TextView {
        val w = dp(widthDp)
        val h = dp(40)
        return TextView(this).apply {
            this.text = text
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(w, h).apply {
                marginEnd = dp(4)
            }
            isClickable = true
            isFocusable = true
            setBackgroundColor(Color.TRANSPARENT)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
    }

    private fun showControlBar() {
        if (controlBarView != null) {
            positionControlBar()
            return
        }
        if (!Settings.canDrawOverlays(this)) return

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        cbPrev = makeControlButton("⏮", 40).also {
            it.setOnClickListener { prevSentence() }
        }
        cbPlay = makeControlButton("▶", 40).also {
            it.setOnClickListener { togglePlayPause() }
        }
        cbNext = makeControlButton("⏭", 40).also {
            it.setOnClickListener { nextSentence() }
        }
        cbExpandCollapse = makeControlButton("📕", 44).also {
            it.setOnClickListener {
                if (AppState.floatCollapsed) expandFloat() else collapseFloat()
            }
        }
        cbLock = makeControlButton("🔓", 40)

        val lockGesture = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (AppState.floatLocked) {
                    showToast("双击小锁解锁，长按小锁收起")
                } else {
                    toggleLock()
                }
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (AppState.floatLocked) {
                    toggleLock()
                }
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (AppState.floatLocked) {
                    collapseFloat()
                }
            }
        })

        cbLock?.setOnTouchListener { _, event ->
            lockGesture.onTouchEvent(event)
            true
        }

        bar.addView(cbPrev)
        bar.addView(cbPlay)
        bar.addView(cbNext)
        bar.addView(cbExpandCollapse)
        bar.addView(cbLock)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        controlBarView = bar
        controlBarParams = lp
        windowManager.addView(bar, lp)
        updateControlBarStyle()
        updatePlayButtons()
        bar.post { positionControlBar() }
    }

    private fun hideControlBar() {
        controlBarView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        controlBarView = null
        controlBarParams = null
        cbPrev = null
        cbPlay = null
        cbNext = null
        cbExpandCollapse = null
        cbLock = null
    }

    private fun updateControlBarStyle() {
        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        cbPrev?.setTextColor(theme.textNext)
        cbPlay?.setTextColor(theme.textCurrent)
        cbNext?.setTextColor(theme.textNext)
        cbExpandCollapse?.setTextColor(theme.accent)
        cbLock?.setTextColor(theme.accent)
        updateExpandCollapseButton()
    }

    private fun updateExpandCollapseButton() {
        cbExpandCollapse?.text = if (AppState.floatCollapsed) "📖" else "📕"
    }

    private fun cycleLineCount() {
        AppState.lineCount = when {
            AppState.lineCount >= 5 -> 1
            else -> AppState.lineCount + 1
        }
        Prefs.saveSettings(this)
        applyFloatStyle()
        notifyState()
        showToast("悬浮窗行数：${AppState.lineCount} 行")
    }

    private fun cycleFloatTheme() {
        AppState.floatThemeIndex = (AppState.floatThemeIndex + 1) % AppState.floatThemes.size
        Prefs.saveSettings(this)
        applyFloatStyle()
        if (AppState.floatLocked) {
            updateLockHandleStyle()
            positionLockHandle()
        }
        notifyState()
        val name = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }.name
        showToast("悬浮窗配色：$name")
    }

    private fun updatePlayButtons() {
        cbPlay?.text = if (AppState.isPlaying) "⏸" else "▶"
    }

    private fun positionControlBar() {
        val bar = controlBarView ?: return
        val lp = controlBarParams ?: return
        val fv = floatView ?: return
        val fp = floatParams ?: return
        if (!isFloating || AppState.floatLocked || AppState.floatCollapsed) return

        val screen = screenSize()
        val panelW = if (fp.width > 0) fp.width else fv.width.coerceAtLeast(dp(120))
        val panelH = if (fv.height > 0) fv.height else dp(60)
        val panelX = fp.x
        val panelY = fp.y

        bar.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val barW = bar.measuredWidth.coerceAtLeast(dp(220))
        val barH = bar.measuredHeight.coerceAtLeast(dp(44))
        val gap = dp(6)

        var cx = panelX + (panelW - barW) / 2
        cx = cx.coerceIn(dp(4), (screen.x - barW - dp(4)).coerceAtLeast(dp(4)))

        var cy = panelY + panelH + gap
        if (cy + barH > screen.y - dp(16)) {
            cy = panelY - barH - gap
        }
        if (cy < dp(8)) {
            cy = (panelY + panelH + gap).coerceAtMost((screen.y - barH - dp(8)).coerceAtLeast(dp(8)))
        }

        lp.x = cx
        lp.y = cy
        try {
            windowManager.updateViewLayout(bar, lp)
        } catch (_: Exception) {
        }
    }

    private fun showLockHandle() {
        if (lockView != null) {
            positionLockHandle()
            return
        }
        if (!Settings.canDrawOverlays(this)) return

        val size = dp(44)
        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        val lockBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xCC000000.toInt())
            setStroke(dp(1), theme.accent)
        }
        val lv = TextView(this).apply {
            text = "🔒"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(theme.accent)
            background = lockBg
            elevation = dp(4).toFloat()
        }

        val lp = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        val gesture = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                showToast("双击小锁解锁，长按小锁收起")
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                toggleLock()
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                collapseFloat()
            }
        })

        lv.setOnTouchListener { _, event ->
            gesture.onTouchEvent(event)
            true
        }

        lockView = lv
        lockParams = lp
        windowManager.addView(lv, lp)
        positionLockHandle()
    }

    private fun updateLockHandleStyle() {
        val lv = lockView as? TextView ?: return
        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        val lockBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xCC000000.toInt())
            setStroke(dp(1), theme.accent)
        }
        lv.background = lockBg
        lv.setTextColor(theme.accent)
    }

    private fun positionLockHandle() {
        val lv = lockView ?: return
        val lp = lockParams ?: return
        val fv = floatView ?: return
        val fp = floatParams ?: return
        if (!isFloating || !AppState.floatLocked || AppState.floatCollapsed) return

        val screen = screenSize()
        val size = dp(44)
        val gap = dp(6)

        val panelW = if (fp.width > 0) fp.width else fv.width.coerceAtLeast(dp(120))
        val panelH = if (fv.height > 0) fv.height else dp(60)
        val panelX = fp.x
        val panelY = fp.y

        var x = panelX + panelW + gap
        var y = panelY

        if (x + size > screen.x - dp(4)) {
            x = panelX + panelW - size
            y = panelY - size - gap
        }
        if (y < dp(8)) {
            x = panelX + panelW - size
            y = panelY + panelH + gap
        }

        x = x.coerceIn(dp(4), (screen.x - size - dp(4)).coerceAtLeast(dp(4)))
        y = y.coerceIn(dp(8), (screen.y - size - dp(16)).coerceAtLeast(dp(8)))

        lp.x = x
        lp.y = y
        try {
            windowManager.updateViewLayout(lv, lp)
        } catch (_: Exception) {
        }
    }

    private fun hideLockHandle() {
        lockView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        lockView = null
        lockParams = null
    }

    private fun toggleLock() {
        if (!isFloating) {
            showFloat()
            return
        }
        AppState.floatLocked = !AppState.floatLocked
        Prefs.saveSettings(this)

        val p = floatParams
        if (p != null) {
            p.flags = if (AppState.floatLocked) {
                p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            }
            try {
                windowManager.updateViewLayout(floatView, p)
            } catch (_: Exception) {
            }
        }

        if (AppState.floatLocked) {
            hideControlBar()
            showLockHandle()
            floatView?.post { positionLockHandle() }
            showToast("已锁定穿透：双击小锁解锁，长按小锁收起")
        } else {
            hideLockHandle()
            showControlBar()
            floatView?.post { positionControlBar() }
            showToast("已解锁：可拖动面板，📕 可收起")
        }
        updateExpandCollapseButton()
        notifyState()
    }

    private fun showCollapsedButton() {
        if (collapsedView != null) {
            positionCollapsedButton()
            return
        }
        if (!Settings.canDrawOverlays(this)) return

        val size = dp(44)
        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xCC000000.toInt())
            setStroke(dp(1), theme.accent)
        }
        val cv = TextView(this).apply {
            text = "📖"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = bg
            elevation = dp(4).toFloat()
        }

        val lp = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        val screen = screenSize()
        var x = AppState.collapsedX
        var y = AppState.collapsedY
        if (x < 0 || x > screen.x) x = (screen.x - size - dp(12)).coerceAtLeast(dp(8))
        if (y < 0 || y > screen.y) y = (screen.y / 3).coerceAtLeast(dp(48))
        lp.x = x
        lp.y = y

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var moved = false

        cv.setOnClickListener {
            if (!moved) expandFloat()
        }

        cv.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) moved = true
                    if (moved) {
                        val sc = screenSize()
                        lp.x = (startX + dx).coerceIn(0, (sc.x - size).coerceAtLeast(0))
                        lp.y = (startY + dy).coerceIn(dp(8), (sc.y - size - dp(48)).coerceAtLeast(dp(8)))
                        try {
                            windowManager.updateViewLayout(cv, lp)
                        } catch (_: Exception) {
                        }
                    }
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        val sc = screenSize()
                        lp.x = if (lp.x + size / 2 < sc.x / 2) 0 else (sc.x - size).coerceAtLeast(0)
                        try {
                            windowManager.updateViewLayout(cv, lp)
                        } catch (_: Exception) {
                        }
                        AppState.collapsedX = lp.x
                        AppState.collapsedY = lp.y
                        Prefs.saveSettings(this)
                    }
                }
            }
            false
        }

        collapsedView = cv
        collapsedParams = lp
        windowManager.addView(cv, lp)
    }

    private fun hideCollapsedButton() {
        collapsedView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        collapsedView = null
        collapsedParams = null
    }

    private fun positionCollapsedButton() {
        val lp = collapsedParams ?: return
        val sc = screenSize()
        val size = dp(44)
        lp.x = lp.x.coerceIn(0, (sc.x - size).coerceAtLeast(0))
        lp.y = lp.y.coerceIn(dp(8), (sc.y - size - dp(48)).coerceAtLeast(dp(8)))
        try {
            collapsedView?.let { windowManager.updateViewLayout(it, lp) }
        } catch (_: Exception) {
        }
    }

    private fun collapseFloat() {
        if (!AppState.floatVisible && floatView == null) {
            showToast("悬浮窗未显示")
            return
        }
        AppState.floatCollapsed = true
        Prefs.saveSettings(this)
        saveFloatPosition()
        hideControlBar()
        hideLockHandle()
        val v = floatView
        if (v != null) {
            try {
                windowManager.removeView(v)
            } catch (_: Exception) {
            }
        }
        floatView = null
        tvCurrent = null
        tvNext = null
        tvNext2 = null
        tvNext3 = null
        tvNext4 = null
        floatParams = null
        isFloating = false
        showCollapsedButton()
        notifyState()
        showToast("悬浮窗已收起，单击 📖 展开")
    }

    private fun expandFloat() {
        hideCollapsedButton()
        AppState.floatCollapsed = false
        Prefs.saveSettings(this)
        showFloat()
        notifyState()
        if (AppState.floatLocked) {
            showLockHandle()
            floatView?.post { positionLockHandle() }
        } else {
            showControlBar()
            floatView?.post { positionControlBar() }
        }
        updateExpandCollapseButton()
        showToast("悬浮窗已展开")
    }

    private fun hideAllFloatingWindows() {
        hideControlBar()
        hideLockHandle()
        hideCollapsedButton()
        val v = floatView
        if (v != null) {
            try {
                windowManager.removeView(v)
            } catch (_: Exception) {
            }
        }
        floatView = null
        tvCurrent = null
        tvNext = null
        tvNext2 = null
        tvNext3 = null
        tvNext4 = null
        floatParams = null
        isFloating = false
        AppState.floatVisible = false
    }

    private fun snapToEdge() {
        val view = floatView ?: return
        val p = floatParams ?: return
        val screen = screenSize()
        val w = view.width.coerceAtLeast(dp(100))
        p.x = if (p.x + w / 2 < screen.x / 2) 0 else (screen.x - w).coerceAtLeast(0)
        try {
            windowManager.updateViewLayout(view, p)
        } catch (_: Exception) {
        }
        saveFloatPosition()
        positionControlBar()
        positionLockHandle()
    }

    private fun saveFloatPosition() {
        val p = floatParams ?: return
        AppState.floatX = p.x
        AppState.floatY = p.y
        Prefs.saveSettings(this)
    }

    private fun resetFloatPos() {
        AppState.floatX = -1
        AppState.floatY = -1
        AppState.collapsedX = -1
        AppState.collapsedY = -1
        Prefs.saveSettings(this)
        if (isFloating && floatView != null && floatParams != null) {
            val screen = screenSize()
            val w = clampWidthPx(AppState.floatWidthDp, screen.x)
            val p = floatParams!!
            p.x = (screen.x - w - dp(12)).coerceAtLeast(0)
            p.y = (screen.y / 4).coerceAtLeast(dp(48))
            try {
                windowManager.updateViewLayout(floatView, p)
            } catch (_: Exception) {
            }
            saveFloatPosition()
            positionControlBar()
            positionLockHandle()
        } else if (collapsedView != null && collapsedParams != null) {
            val screen = screenSize()
            val p = collapsedParams!!
            p.x = (screen.x - dp(44) - dp(12)).coerceAtLeast(0)
            p.y = (screen.y / 3).coerceAtLeast(dp(48))
            try {
                windowManager.updateViewLayout(collapsedView, p)
            } catch (_: Exception) {
            }
            AppState.collapsedX = p.x
            AppState.collapsedY = p.y
            Prefs.saveSettings(this)
        }
        showToast("悬浮窗位置已重置")
    }

    private fun hideFloat() {
        hideAllFloatingWindows()
        AppState.floatVisible = false
        AppState.floatCollapsed = false
        AppState.floatLocked = false
        Prefs.saveSettings(this)
    }

    private fun screenSize(): Point {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = windowManager.currentWindowMetrics.bounds
            Point(b.width(), b.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            Point(dm.widthPixels, dm.heightPixels)
        }
    }

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun dpF(v: Int): Float =
        v * resources.displayMetrics.density

    private fun showToast(msg: String) {
        mainHandler.post {
            Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        mainHandler.post {
            if (isFloating && floatView != null && floatParams != null) {
                val screen = screenSize()
                val p = floatParams!!
                val newW = clampWidthPx(AppState.floatWidthDp, screen.x)
                p.width = newW
                val w = newW
                val h = floatView?.height ?: dp(80)
                p.x = p.x.coerceIn(0, (screen.x - w).coerceAtLeast(0))
                p.y = p.y.coerceIn(dp(8), (screen.y - h - dp(48)).coerceAtLeast(dp(8)))
                try {
                    windowManager.updateViewLayout(floatView, p)
                } catch (_: Exception) {
                }
                saveFloatPosition()
                positionControlBar()
                positionLockHandle()
            } else if (collapsedView != null) {
                positionCollapsedButton()
            }
        }
    }

    override fun onDestroy() {
        AppState.serviceRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: Exception) {
        }
        hideAllFloatingWindows()
        activeUtteranceId = null
        tts?.stop()
        tts?.shutdown()
        abandonFocus()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_LOAD_URI = "ACTION_LOAD_URI"
        const val ACTION_PLAY_PAUSE = "ACTION_PLAY_PAUSE"
        const val ACTION_PAUSE = "ACTION_PAUSE"
        const val ACTION_RESUME = "ACTION_RESUME"
        const val ACTION_STOP = "ACTION_STOP"
        const val ACTION_PREV_SENTENCE = "ACTION_PREV_SENTENCE"
        const val ACTION_NEXT_SENTENCE = "ACTION_NEXT_SENTENCE"
        const val ACTION_PREV_CHAPTER = "ACTION_PREV_CHAPTER"
        const val ACTION_NEXT_CHAPTER = "ACTION_NEXT_CHAPTER"
        const val ACTION_SEEK_SENTENCE = "ACTION_SEEK_SENTENCE"
        const val ACTION_TOGGLE_FLOAT = "ACTION_TOGGLE_FLOAT"
        const val ACTION_COLLAPSE_FLOAT = "ACTION_COLLAPSE_FLOAT"
        const val ACTION_EXPAND_FLOAT = "ACTION_EXPAND_FLOAT"
        const val ACTION_TOGGLE_LOCK = "ACTION_TOGGLE_LOCK"
        const val ACTION_UNLOCK_FLOAT = "ACTION_UNLOCK_FLOAT"
        const val ACTION_CYCLE_LINES = "ACTION_CYCLE_LINES"
        const val ACTION_CYCLE_THEME = "ACTION_CYCLE_THEME"
        const val ACTION_CYCLE_TIMER = "ACTION_CYCLE_TIMER"
        const val ACTION_UPDATE_FLOAT_SETTINGS = "ACTION_UPDATE_FLOAT_SETTINGS"
        const val ACTION_UPDATE_TTS_PARAMS = "ACTION_UPDATE_TTS_PARAMS"
        const val ACTION_SET_TIMER = "ACTION_SET_TIMER"
        const val ACTION_REINIT_TTS = "ACTION_REINIT_TTS"
        const val ACTION_RESET_FLOAT_POS = "ACTION_RESET_FLOAT_POS"
    }
}