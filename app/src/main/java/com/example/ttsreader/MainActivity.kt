package com.example.ttsreader

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private var updatingUi = false

    private lateinit var tvEngineStatus: TextView
    private lateinit var tvTimerStatus: TextView
    private lateinit var tvEmptyBooks: TextView
    private lateinit var booksContainer: LinearLayout
    private lateinit var btnFloatToggle: Button
    private lateinit var btnLockToggle: Button
    private lateinit var btnPrevLineToggle: Button
    private lateinit var btnAutoFitToggle: Button
    private lateinit var btnStrokeToggle: Button
    private lateinit var seekStrokeWidth: SeekBar
    private lateinit var tvStrokeWidthVal: TextView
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
    private lateinit var seekCornerRadius: SeekBar
    private lateinit var tvCornerVal: TextView
    private lateinit var tvScreenInfo: TextView
    private lateinit var btnFloatTheme: Button
    private lateinit var btnLines1: Button
    private lateinit var btnLines2: Button
    private lateinit var btnLines3: Button
    private lateinit var btnLines4: Button
    private lateinit var btnLines5: Button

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
            val title = queryDisplayName(uri)
            BookStore.addOrUpdate(this, uri.toString(), title)
            refreshBookshelf()
            Toast.makeText(this, "已添加到书架：$title", Toast.LENGTH_SHORT).show()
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

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        checkTtsEngine()
        refreshBookshelf()
        refreshUi()
    }

    private fun bindViews() {
        tvEngineStatus = findViewById(R.id.tvEngineStatus)
        tvTimerStatus = findViewById(R.id.tvTimerStatus)
        tvEmptyBooks = findViewById(R.id.tvEmptyBooks)
        booksContainer = findViewById(R.id.booksContainer)
        btnFloatToggle = findViewById(R.id.btnFloatToggle)
        btnLockToggle = findViewById(R.id.btnLockToggle)
        btnPrevLineToggle = findViewById(R.id.btnPrevLineToggle)
        btnAutoFitToggle = findViewById(R.id.btnAutoFitToggle)
        btnStrokeToggle = findViewById(R.id.btnStrokeToggle)
        seekStrokeWidth = findViewById(R.id.seekStrokeWidth)
        tvStrokeWidthVal = findViewById(R.id.tvStrokeWidthVal)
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
        seekCornerRadius = findViewById(R.id.seekCornerRadius)
        tvCornerVal = findViewById(R.id.tvCornerVal)
        tvScreenInfo = findViewById(R.id.tvScreenInfo)
        btnFloatTheme = findViewById(R.id.btnFloatTheme)
        btnLines1 = findViewById(R.id.btnLines1)
        btnLines2 = findViewById(R.id.btnLines2)
        btnLines3 = findViewById(R.id.btnLines3)
        btnLines4 = findViewById(R.id.btnLines4)
        btnLines5 = findViewById(R.id.btnLines5)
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

        findViewById<Button>(R.id.btnSpeed1).setOnClickListener { setSpeedValue(1.0f) }
        findViewById<Button>(R.id.btnSpeed2).setOnClickListener { setSpeedValue(2.0f) }
        findViewById<Button>(R.id.btnSpeed3).setOnClickListener { setSpeedValue(3.0f) }
        findViewById<Button>(R.id.btnSpeed5).setOnClickListener { setSpeedValue(5.0f) }

        btnFloatToggle.setOnClickListener {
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

        btnPrevLineToggle.setOnClickListener {
            AppState.showPrevLine = !AppState.showPrevLine
            pushFloatSettings()
            refreshUi()
            Toast.makeText(
                this,
                if (AppState.showPrevLine) "已开启：第一行显示上一句" else "已关闭：第一行显示当前句",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnAutoFitToggle.setOnClickListener {
            AppState.autoFitChars = !AppState.autoFitChars
            pushFloatSettings()
            refreshUi()
            Toast.makeText(
                this,
                if (AppState.autoFitChars) "已开启：按屏幕宽度自动适配显示字数" else "已关闭：固定 40 字符显示",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnStrokeToggle.setOnClickListener {
            AppState.strokeEnabled = !AppState.strokeEnabled
            pushFloatSettings()
            refreshUi()
            Toast.makeText(
                this,
                if (AppState.strokeEnabled) "字体描边已开启" else "字体描边已关闭",
                Toast.LENGTH_SHORT
            ).show()
        }

        seekStrokeWidth.max = 5
        seekStrokeWidth.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                val v = (progress + 1).coerceIn(1, 6)
                AppState.strokeWidthDp = v
                tvStrokeWidthVal.text = "${v}dp"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                pushFloatSettings()
            }
        })

        btnLines1.setOnClickListener { setLineCount(1) }
        btnLines2.setOnClickListener { setLineCount(2) }
        btnLines3.setOnClickListener { setLineCount(3) }
        btnLines4.setOnClickListener { setLineCount(4) }
        btnLines5.setOnClickListener { setLineCount(5) }

        setupTtsSeekBars()
        setupFloatSettingViews()
        setupTimerButtons()
    }

    private fun setupTtsSeekBars() {
        seekSpeed.max = 450
        seekPitch.max = 100

        seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                val value = (progress + 50) / 100f
                AppState.speed = value.coerceIn(0.5f, 5.0f)
                tvSpeedVal.text = String.format(Locale.US, "%.2fx", AppState.speed)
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
                AppState.pitch = value.coerceIn(0.5f, 1.5f)
                tvPitchVal.text = String.format(Locale.US, "%.2fx", AppState.pitch)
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

    private fun setSpeedValue(value: Float) {
        val v = value.coerceIn(0.5f, 5.0f)
        AppState.speed = v
        updatingUi = true
        seekSpeed.progress = ((v - 0.5f) * 100).toInt().coerceIn(0, 450)
        tvSpeedVal.text = String.format(Locale.US, "%.2fx", v)
        updatingUi = false
        Prefs.saveSettings(this)
        if (AppState.serviceRunning) {
            val i = Intent(this, TtsService::class.java)
                .setAction(TtsService.ACTION_UPDATE_TTS_PARAMS)
            startService(i)
        }
    }

    private fun setupFloatSettingViews() {
        seekFontSize.max = 16
        seekFloatWidth.max = 1440
        seekFloatAlpha.max = 80
        seekCornerRadius.max = 32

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

        seekCornerRadius.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingUi) return
                AppState.floatCornerRadiusDp = progress.coerceIn(0, 32)
                tvCornerVal.text = "${AppState.floatCornerRadiusDp}dp"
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

        findViewById<Button>(R.id.btnAutoWidth).setOnClickListener {
            val target = (getScreenWidthDp() * 0.90f).toInt().coerceIn(160, 1600)
            applyAutoWidth(target, "已适配当前屏幕宽度 90%：${target}dp")
        }

        findViewById<Button>(R.id.btnAutoWidthFull).setOnClickListener {
            val target = getScreenWidthDp().coerceIn(160, 1600)
            applyAutoWidth(target, "已铺满当前屏幕：${target}dp")
        }

        findViewById<Button>(R.id.btnResetFloatPos).setOnClickListener {
            AppState.floatX = -1
            AppState.floatY = -1
            AppState.collapsedX = -1
            AppState.collapsedY = -1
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

    private fun applyAutoWidth(targetDp: Int, toastMsg: String) {
        AppState.floatWidthDp = targetDp
        updatingUi = true
        seekFloatWidth.progress = (targetDp - 160).coerceIn(0, 1440)
        tvWidthVal.text = "${targetDp}dp"
        updatingUi = false
        pushFloatSettings()
        refreshUi()
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
    }

    private fun getScreenWidthPx(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.width()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels
        }
    }

    private fun getScreenWidthDp(): Int {
        val density = resources.displayMetrics.density.coerceAtLeast(0.1f)
        return (getScreenWidthPx() / density).toInt()
    }

    private fun updateScreenInfo() {
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val orient = if (isLand) "横屏" else "竖屏"
        val dpW = getScreenWidthDp()
        val pxW = getScreenWidthPx()
        tvScreenInfo.text = "当前屏幕：$orient · 可用宽度 ${dpW}dp（${pxW}px）"
    }

    private fun setLineCount(count: Int) {
        AppState.lineCount = count.coerceIn(1, 5)
        pushFloatSettings()
        refreshUi()
        Toast.makeText(this, "悬浮窗将显示 ${AppState.lineCount} 行", Toast.LENGTH_SHORT).show()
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
        findViewById<Button>(R.id.btnTimer45).setOnClickListener { setTimer(45) }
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
                tvEngineStatus.text = "默认 TTS：${AppState.ttsEngineLabel}（点击小说开始朗读后检测）"
                tvEngineStatus.setTextColor(0xFFEF6C00.toInt())
            }
            else -> {
                tvEngineStatus.text = "TTS 引擎：未检测，请确保 MultiTTS 已设为系统默认"
                tvEngineStatus.setTextColor(0xFFC62828.toInt())
            }
        }
    }

    private fun refreshBookshelf() {
        val books = BookStore.load(this)
        booksContainer.removeAllViews()
        if (books.isEmpty()) {
            tvEmptyBooks.visibility = View.VISIBLE
            return
        }
        tvEmptyBooks.visibility = View.GONE
        val density = resources.displayMetrics.density

        for (book in books) {
            val card = MaterialCardView(this).apply {
                radius = 10f * density
                cardElevation = 2f * density
                useCompatPadding = true
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8 * density).toInt()
                }
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    (12 * density).toInt(),
                    (10 * density).toInt(),
                    (8 * density).toInt(),
                    (10 * density).toInt()
                )
            }

            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }

            val tvTitle = TextView(this).apply {
                text = book.title
                textSize = 15f
                setTypeface(typeface, Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val progressText = if (book.chapter > 0 || book.sentence > 0 || book.page > 0) {
                "已读到：第 ${book.chapter + 1} 章 · 第 ${book.sentence + 1} 句 · 第 ${book.page + 1} 页"
            } else {
                "尚未开始阅读"
            }
            val tvProg = TextView(this).apply {
                text = progressText
                textSize = 12f
                setTextColor(0xFF888888.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, (2 * density).toInt(), 0, 0)
            }

            infoCol.addView(tvTitle)
            infoCol.addView(tvProg)

            val btnDel = Button(this).apply {
                text = "删除"
                textSize = 11f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (36 * density).toInt()
                )
                setOnClickListener {
                    BookStore.remove(this@MainActivity, book.uri)
                    refreshBookshelf()
                    Toast.makeText(this@MainActivity, "已从书架移除", Toast.LENGTH_SHORT).show()
                }
            }

            row.addView(infoCol)
            row.addView(btnDel)
            card.addView(row)

            card.setOnClickListener {
                val intent = Intent(this@MainActivity, ReaderActivity::class.java).apply {
                    putExtra("uri", book.uri)
                    putExtra("title", book.title)
                }
                startActivity(intent)
            }

            booksContainer.addView(card)
        }
    }

    private fun refreshUi() {
        refreshEngineText()
        updateScreenInfo()

        btnFloatToggle.text = if (AppState.floatVisible) "隐藏悬浮窗" else "显示悬浮窗"
        btnLockToggle.text = if (AppState.floatLocked) "解锁悬浮窗（当前穿透）" else "锁定悬浮窗（穿透）"
        btnPrevLineToggle.text = if (AppState.showPrevLine) {
            "显示上一句：开启（点击切换）"
        } else {
            "显示上一句：关闭（点击切换）"
        }
        btnAutoFitToggle.text = if (AppState.autoFitChars) {
            "自动适配屏幕字数：开启（点击切换）"
        } else {
            "自动适配屏幕字数：关闭（点击切换）"
        }
        btnStrokeToggle.text = if (AppState.strokeEnabled) {
            "字体描边：开启（点击切换）"
        } else {
            "字体描边：关闭（点击切换）"
        }

        updatingUi = true
        seekSpeed.progress = ((AppState.speed - 0.5f) * 100).toInt().coerceIn(0, 450)
        tvSpeedVal.text = String.format(Locale.US, "%.2fx", AppState.speed)
        seekPitch.progress = ((AppState.pitch - 0.5f) * 100).toInt().coerceIn(0, 100)
        tvPitchVal.text = String.format(Locale.US, "%.2fx", AppState.pitch)

        seekStrokeWidth.progress = (AppState.strokeWidthDp - 1).coerceIn(0, 5)
        tvStrokeWidthVal.text = "${AppState.strokeWidthDp}dp"

        seekFontSize.progress = (AppState.floatFontSize - 12).coerceIn(0, 16)
        tvFontSizeVal.text = "${AppState.floatFontSize}sp"
        seekFloatWidth.progress = (AppState.floatWidthDp - 160).coerceIn(0, 1440)
        tvWidthVal.text = "${AppState.floatWidthDp}dp"
        seekFloatAlpha.progress = (AppState.floatAlphaPercent - 20).coerceIn(0, 80)
        tvAlphaVal.text = "${AppState.floatAlphaPercent}%"
        seekCornerRadius.progress = AppState.floatCornerRadiusDp.coerceIn(0, 32)
        tvCornerVal.text = "${AppState.floatCornerRadiusDp}dp"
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
        btnLines4.alpha = if (AppState.lineCount == 4) 1f else 0.45f
        btnLines5.alpha = if (AppState.lineCount == 5) 1f else 0.45f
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
        if (name.isBlank()) name = uri.lastPathSegment ?: "未知小说"
        return name.substringBeforeLast('.').ifBlank { "未知小说" }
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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateScreenInfo()
        refreshUi()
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
        refreshBookshelf()
        updateScreenInfo()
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