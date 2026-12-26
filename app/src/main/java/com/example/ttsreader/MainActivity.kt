package com.example.ttsreader

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var selectedUri: Uri? = null
    private var selectedTitle: String? = null
    private var updatingUi = false
    private var pendingSeekIndex = -1

    private lateinit var tvEngineStatus: TextView
    private lateinit var tvBookInfo: TextView
    private lateinit var tvChapterInfo: TextView
    private lateinit var tvCurrentPreview: TextView
    private lateinit var tvNextPreview: TextView
    private lateinit var seekSentence: SeekBar
    private lateinit var btnPlayPause: Button
    private lateinit var btnFloatToggle: Button
    private lateinit var btnLockToggle: Button
    private lateinit var tvTimerStatus: TextView
    private lateinit var seekSpeed: SeekBar
    private lateinit var tvSpeedVal: TextView
    private lateinit var seekPitch: SeekBar
    private lateinit var tvPitchVal: TextView
    private lateinit var seekFontSize: SeekBar
    private lateinit var tvFontSizeVal: TextView
    private lateinit var seekFloatWidth: SeekBar
    private lateinit var tvWidthVal: TextView
    private lateinit var seekFloatAlpha: SeekBar
    private lateinit var tvAlphaVal: TextView
    private lateinit var btnFloatTheme: Button
    private lateinit var btnLines1: Button
    private lateinit var btnLines2: Button
    private lateinit var btnLines3: Button

    private val mainHandler = Handler(Looper.getMainLooper())

    private val ticker = object : Runnable {
        override fun run() {
            updateTimerText()
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshUi()
        }
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            selectedUri = uri
            selectedTitle = queryDisplayName(uri)
            refreshUi()
        }
    }

    private val requestOverlay = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    private val requestNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        val sp = getSharedPreferences("tts_reader_prefs", Context.MODE_PRIVATE)
        val dm = sp.getInt("darkMode", -1)
        val isDark = if (dm != -1) {
            dm == 1
        } else {
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        AppCompatDelegate.setDefaultNightMode(
            if (isDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
        super.onCreate(savedInstanceState)
        Prefs.loadSettings(this)
        setContentView(R.layout.activity_main)

        bindViews()
        setupListeners()

        selectedUri = AppState.bookUri?.let { Uri.parse(it) }
        selectedTitle = AppState.bookTitle

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        checkTtsEngine()
        refreshUi()
    }

    private fun bindViews() {
        tvEngineStatus = findViewById(R.id.tvEngineStatus)
        tvBookInfo = findViewById(R.id.tvBookInfo)
        tvChapterInfo = findViewById(R.id.tvChapterInfo)
        tvCurrentPreview = findViewById(R.id.tvCurrentPreview)
        tvNextPreview = findViewById(R.id.tvNextPreview)
        seekSentence = findViewById(R.id.seekSentence)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnFloatToggle = findViewById(R.id.btnFloatToggle)
        btnLockToggle = findViewById(R.id.btnLockToggle)
        tvTimerStatus = findViewById(R.id.tvTimerStatus)
        seekSpeed = findViewById(R.id.seekSpeed)
        tvSpeedVal = findViewById(R.id.tvSpeedVal)
        seekPitch = findViewById(R.id.seekPitch)
        tvPitchVal = findViewById(R.id.tvPitchVal)
        seekFontSize = findViewById(R.id.seekFontSize)
        tvFontSizeVal = findViewById(R.id.tvFontSizeVal)
        seekFloatWidth = findViewById(R.id.seekFloatWidth)
        tvWidthVal = findViewById(R.id.tvWidthVal)
        seekFloatAlpha = findViewById(R.id.seekFloatAlpha)
        tvAlphaVal = findViewById(R.id.tvAlphaVal)
        btnFloatTheme = findViewById(R.id.btnFloatTheme)
        btnLines1 = findViewById(R.id.btnLines1)
        btnLines2 = findViewById(R.id.btnLines2)
        btnLines3 = findViewById(R.id.btnLines3)
    }

    private fun setupListeners() {
        findViewById<Button>(R.id.btnTheme).setOnClickListener { toggleTheme() }

        findViewById<Button>(R.id.btnTtsSettings).setOnClickListener {
            try {
                startActivity(Intent("com.android.settings.TTS_SETTINGS"))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        findViewById<Button>(R.id.btnOverlayPerm).setOnClickListener {
            ensureOverlayPermission()
        }

        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            try {
                val i = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
                startActivity(i)
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: Exception) {
                    Toast.makeText(this, "请手动在系统设置中允许后台运行", Toast.LENGTH_LONG).show()
                }
            }
        }

        findViewById<Button>(R.id.btnReinitTts).setOnClickListener {
            val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_REINIT_TTS)
            ContextCompat.startForegroundService(this, i)
            Toast.makeText(this, "正在重新检测 TTS 引擎", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnPick).setOnClickListener {
            pickFile.launch(arrayOf("text/plain", "*/*"))
        }

        btnPlayPause.setOnClickListener {
            val targetUri = selectedUri ?: AppState.bookUri?.let { Uri.parse(it) }
            if (targetUri == null) {
                Toast.makeText(this, "请先选择 TXT 小说", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val sameBook = targetUri.toString() == AppState.bookUri && AppState.chapters.isNotEmpty()
            when {
                sameBook && AppState.isPlaying -> {
                    sendServiceActionIfRunning(TtsService.ACTION_PAUSE)
                }
                sameBook && AppState.isPaused -> {
                    sendServiceActionIfRunning(TtsService.ACTION_RESUME)
                }
                else -> {
                    if (!Settings.canDrawOverlays(this)) {
                        Toast.makeText(this, "建议允许悬浮窗权限以显示桌面字幕", Toast.LENGTH_SHORT).show()
                        ensureOverlayPermission()
                    }
                    val i = Intent(this, TtsService::class.java).apply {
                        action = TtsService.ACTION_LOAD_URI
                        putExtra("uri", targetUri.toString())
                        putExtra("autoPlay", true)
                    }
                    ContextCompat.startForegroundService(this, i)
                }
            }
        }

        findViewById<Button>(R.id.btnStop).setOnClickListener {
            if (AppState.serviceRunning) {
                val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_STOP)
                startService(i)
            } else {
                Toast.makeText(this, "当前未在朗读", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnPrevChapter).setOnClickListener {
            sendServiceActionIfRunning(TtsService.ACTION_PREV_CHAPTER)
        }
        findViewById<Button>(R.id.btnPrevSentence).setOnClickListener {
            sendServiceActionIfRunning(TtsService.ACTION_PREV_SENTENCE)
        }
        findViewById<Button>(R.id.btnNextSentence).setOnClickListener {
            sendServiceActionIfRunning(TtsService.ACTION_NEXT_SENTENCE)
        }
        findViewById<Button>(R.id.btnNextChapter).setOnClickListener {
            sendServiceActionIfRunning(TtsService.ACTION_NEXT_CHAPTER)
        }

        seekSentence.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !updatingUi) {
                    pendingSeekIndex = progress
                    val ch = AppState.currentChapter()
                    val s = ch?.sentences?.getOrNull(progress)
                    if (s != null) {
                        tvCurrentPreview.text = "当前句：$s"
                        val next = ch.sentences.getOrNull(progress + 1)
                            ?: AppState.chapters.getOrNull(AppState.chapterIndex + 1)?.sentences?.firstOrNull()
                            ?: ""
                        tvNextPreview.text = "下一句：$next"
                    }
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (pendingSeekIndex >= 0) {
                    val b = Bundle().apply { putInt("index", pendingSeekIndex) }
                    sendServiceActionIfRunning(TtsService.ACTION_SEEK_SENTENCE, b)
                    pendingSeekIndex = -1
                }
            }
        })

        setupTtsSeekBars()
        setupFloatSettingViews()
        setupTimerButtons()
    }

    private fun setupTtsSeekBars() {
        seekSpeed.max = 150
        seekPitch.max = 100

        seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                val value = (progress + 50) / 100f
                AppState.speed = value
                tvSpeedVal.text = String.format(Locale.US, "%.2fx", value)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                Prefs.saveSettings(this@MainActivity)
                if (AppState.serviceRunning) {
                    val i = Intent(this@MainActivity, TtsService::class.java)
                        .setAction(TtsService.ACTION_UPDATE_TTS_PARAMS)
                    startService(i)
                }
            }
        })

        seekPitch.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                val value = (progress + 50) / 100f
                AppState.pitch = value
                tvPitchVal.text = String.format(Locale.US, "%.2fx", value)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                Prefs.saveSettings(this@MainActivity)
                if (AppState.serviceRunning) {
                    val i = Intent(this@MainActivity, TtsService::class.java)
                        .setAction(TtsService.ACTION_UPDATE_TTS_PARAMS)
                    startService(i)
                }
            }
        })
    }

    private fun setupFloatSettingViews() {
        seekFontSize.max = 16
        seekFloatWidth.max = 200
        seekFloatAlpha.max = 80

        findViewById<Button>(R.id.btnFloatToggle).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先允许“显示在其他应用上层”权限", Toast.LENGTH_SHORT).show()
                ensureOverlayPermission()
                return@setOnClickListener
            }
            val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_TOGGLE_FLOAT)
            ContextCompat.startForegroundService(this, i)
        }

        btnLockToggle.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先允许悬浮窗权限", Toast.LENGTH_SHORT).show()
                ensureOverlayPermission()
                return@setOnClickListener
            }
            if (AppState.serviceRunning) {
                val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_TOGGLE_LOCK)
                startService(i)
            } else {
                val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_TOGGLE_LOCK)
                ContextCompat.startForegroundService(this, i)
            }
        }

        btnLines1.setOnClickListener { setLineCount(1) }
        btnLines2.setOnClickListener { setLineCount(2) }
        btnLines3.setOnClickListener { setLineCount(3) }

        seekFontSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                val v = progress + 12
                AppState.floatFontSize = v
                tvFontSizeVal.text = "${v}sp"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                pushFloatSettings()
            }
        })

        seekFloatWidth.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                val v = progress + 160
                AppState.floatWidthDp = v
                tvWidthVal.text = "${v}dp"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                pushFloatSettings()
            }
        })

        seekFloatAlpha.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                val v = progress + 20
                AppState.floatAlphaPercent = v
                tvAlphaVal.text = "${v}%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                pushFloatSettings()
            }
        })

        btnFloatTheme.setOnClickListener {
            AppState.floatThemeIndex =
                (AppState.floatThemeIndex + 1) % AppState.floatThemes.size
            pushFloatSettings()
            refreshUi()
        }

        findViewById<Button>(R.id.btnResetFloatPos).setOnClickListener {
            AppState.floatX = -1
            AppState.floatY = -1
            Prefs.saveSettings(this)
            if (AppState.serviceRunning) {
                val i = Intent(this, TtsService::class.java)
                    .setAction(TtsService.ACTION_RESET_FLOAT_POS)
                startService(i)
            } else {
                Toast.makeText(this, "悬浮窗位置已重置", Toast.LENGTH_SHORT).show()
            }
            refreshUi()
        }
    }

    private fun setLineCount(count: Int) {
        AppState.lineCount = count
        pushFloatSettings()
        refreshUi()
    }

    private fun pushFloatSettings() {
        Prefs.saveSettings(this)
        if (AppState.serviceRunning) {
            val i = Intent(this, TtsService::class.java)
                .setAction(TtsService.ACTION_UPDATE_FLOAT_SETTINGS)
            startService(i)
        }
    }

    private fun setupTimerButtons() {
        findViewById<Button>(R.id.btnTimer15).setOnClickListener { setTimer(15) }
        findViewById<Button>(R.id.btnTimer30).setOnClickListener { setTimer(30) }
        findViewById<Button>(R.id.btnTimer60).setOnClickListener { setTimer(60) }
        findViewById<Button>(R.id.btnTimerOff).setOnClickListener { setTimer(0) }
    }

    private fun setTimer(minutes: Int) {
        if (!AppState.serviceRunning) {
            Toast.makeText(this, "请先开始朗读后再设置定时", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(this, TtsService::class.java).apply {
            action = TtsService.ACTION_SET_TIMER
            putExtra("minutes", minutes)
        }
        startService(i)
        updateTimerText()
    }

    private fun sendServiceActionIfRunning(action: String, extras: Bundle? = null) {
        if (!AppState.serviceRunning) {
            Toast.makeText(this, "请先开始朗读", Toast.LENGTH_SHORT).show()
            return
        }
        val i = Intent(this, TtsService::class.java).setAction(action)
        if (extras != null) i.putExtras(extras)
        startService(i)
    }

    private fun toggleTheme() {
        val currentlyDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val nextDark = !currentlyDark
        AppState.darkMode = nextDark
        Prefs.saveTheme(this, nextDark)
        AppCompatDelegate.setDefaultNightMode(
            if (nextDark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    private fun checkTtsEngine() {
        if (!AppState.serviceRunning) {
            val pkg = Settings.Secure.getString(contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH) ?: ""
            AppState.ttsEngineLabel = if (pkg.isBlank()) {
                "未设置"
            } else {
                try {
                    val info = packageManager.getApplicationInfo(pkg, 0)
                    "${packageManager.getApplicationLabel(info)}"
                } catch (_: Exception) {
                    pkg
                }
            }
            AppState.isTtsReady = false
        }
    }

    private fun refreshEngineText() {
        when {
            AppState.serviceRunning && AppState.isTtsReady -> {
                tvEngineStatus.text = "TTS 引擎：${AppState.ttsEngineLabel} · 已就绪"
                tvEngineStatus.setTextColor(0xFF2E7D32.toInt())
            }
            AppState.ttsEngineLabel == "初始化失败" -> {
                tvEngineStatus.text = "TTS 引擎：初始化失败，请把 MultiTTS 设为系统默认"
                tvEngineStatus.setTextColor(0xFFC62828.toInt())
            }
            AppState.ttsEngineLabel != "未检测" && AppState.ttsEngineLabel != "未设置" -> {
                tvEngineStatus.text = "默认 TTS：${AppState.ttsEngineLabel}（点击开始朗读后检测）"
                tvEngineStatus.setTextColor(0xFFEF6C00.toInt())
            }
            else -> {
                tvEngineStatus.text = "TTS 引擎：未检测，请确保 MultiTTS 已设为系统默认"
                tvEngineStatus.setTextColor(0xFFC62828.toInt())
            }
        }
    }

    private fun refreshUi() {
        refreshEngineText()

        val displayUri = selectedUri ?: AppState.bookUri?.let { Uri.parse(it) }
        if (displayUri != null) {
            val sameAsLoaded = displayUri.toString() == AppState.bookUri
            val title = if (sameAsLoaded && AppState.bookTitle.isNotBlank()) {
                AppState.bookTitle
            } else {
                selectedTitle ?: AppState.bookTitle.ifBlank { "已选择文件" }
            }
            tvBookInfo.text = "小说：$title"
        } else {
            tvBookInfo.text = "小说：未选择（点击上方按钮选择 TXT）"
        }

        val ch = AppState.currentChapter()
        val totalCh = AppState.chapters.size
        if (ch != null && totalCh > 0) {
            val totalSent = ch.sentences.size
            val cur = (AppState.sentenceIndex + 1).coerceAtMost(totalSent)
            val percent = if (totalSent > 0) cur * 100 / totalSent else 0
            tvChapterInfo.text = "第 ${AppState.chapterIndex + 1}/$totalCh 章 · 第 $cur/$totalSent 句 · 本章 $percent%"
            tvCurrentPreview.text = "当前句：${AppState.currentSentence()}"
            tvNextPreview.text = "下一句：${AppState.nextSentence()}"
            updatingUi = true
            seekSentence.max = (totalSent - 1).coerceAtLeast(0)
            seekSentence.progress = AppState.sentenceIndex.coerceIn(0, seekSentence.max)
            updatingUi = false
        } else if (AppState.isParsing) {
            tvChapterInfo.text = "正在解析 TXT 并建立章节索引…"
            tvCurrentPreview.text = "当前句：..."
            tvNextPreview.text = "下一句：..."
            updatingUi = true
            seekSentence.max = 0
            seekSentence.progress = 0
            updatingUi = false
        } else if (AppState.bookUri != null) {
            tvChapterInfo.text = "上次进度：第 ${AppState.chapterIndex + 1} 章 · 第 ${AppState.sentenceIndex + 1} 句（点击“开始朗读”继续）"
            tvCurrentPreview.text = "当前句：已记住上次位置"
            tvNextPreview.text = "下一句：加载后显示"
            updatingUi = true
            seekSentence.max = 0
            seekSentence.progress = 0
            updatingUi = false
        } else {
            tvChapterInfo.text = "尚未加载章节"
            tvCurrentPreview.text = "当前句：未开始"
            tvNextPreview.text = "下一句：未开始"
            updatingUi = true
            seekSentence.max = 0
            seekSentence.progress = 0
            updatingUi = false
        }

        val hasDifferentSelection = selectedUri != null &&
            selectedUri.toString() != AppState.bookUri
        btnPlayPause.text = when {
            AppState.isParsing -> "解析中…"
            hasDifferentSelection -> "朗读所选小说"
            AppState.isPlaying -> "暂停"
            AppState.isPaused -> "继续"
            else -> "开始朗读"
        }

        btnFloatToggle.text = if (AppState.floatVisible) "隐藏悬浮窗" else "显示悬浮窗"
        btnLockToggle.text = if (AppState.floatLocked) "解锁悬浮窗（当前穿透）" else "锁定悬浮窗（穿透）"

        updatingUi = true
        seekSpeed.progress = ((AppState.speed - 0.5f) * 100).toInt().coerceIn(0, 150)
        tvSpeedVal.text = String.format(Locale.US, "%.2fx", AppState.speed)
        seekPitch.progress = ((AppState.pitch - 0.5f) * 100).toInt().coerceIn(0, 100)
        tvPitchVal.text = String.format(Locale.US, "%.2fx", AppState.pitch)

        seekFontSize.progress = (AppState.floatFontSize - 12).coerceIn(0, 16)
        tvFontSizeVal.text = "${AppState.floatFontSize}sp"
        seekFloatWidth.progress = (AppState.floatWidthDp - 160).coerceIn(0, 200)
        tvWidthVal.text = "${AppState.floatWidthDp}dp"
        seekFloatAlpha.progress = (AppState.floatAlphaPercent - 20).coerceIn(0, 80)
        tvAlphaVal.text = "${AppState.floatAlphaPercent}%"
        updatingUi = false

        val theme = AppState.floatThemes.getOrElse(AppState.floatThemeIndex) {
            AppState.floatThemes[0]
        }
        btnFloatTheme.text = "悬浮窗配色：${theme.name}（点击切换）"

        highlightLineButtons()
        updateTimerText()
    }

    private fun highlightLineButtons() {
        btnLines1.alpha = if (AppState.lineCount == 1) 1f else 0.45f
        btnLines2.alpha = if (AppState.lineCount == 2) 1f else 0.45f
        btnLines3.alpha = if (AppState.lineCount == 3) 1f else 0.45f
    }

    private fun updateTimerText() {
        val end = AppState.timerEndAt
        if (end > System.currentTimeMillis()) {
            val totalSec = ((end - System.currentTimeMillis()) / 1000).toInt()
            val m = totalSec / 60
            val s = totalSec % 60
            tvTimerStatus.text = String.format(Locale.US, "定时关闭：剩余 %02d:%02d", m, s)
        } else {
            tvTimerStatus.text = "定时关闭：未开启"
        }
    }

    private fun queryDisplayName(uri: Uri): String {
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
        if (name.isBlank()) name = uri.lastPathSegment ?: "已选择文件"
        return name.substringBeforeLast('.').ifBlank { "已选择文件" }
    }

    private fun ensureOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            requestOverlay.launch(intent)
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            stateReceiver,
            IntentFilter(AppState.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        checkTtsEngine()
        refreshUi()
        mainHandler.post(ticker)
    }

    override fun onResume() {
        super.onResume()
        checkTtsEngine()
        refreshUi()
    }

    override fun onStop() {
        mainHandler.removeCallbacks(ticker)
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }
}
