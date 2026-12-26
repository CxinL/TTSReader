package com.example.ttsreader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors
import kotlin.math.abs

class ReaderActivity : AppCompatActivity() {

    private var uriStr: String = ""
    private var bookTitle: String = "未选择小说"
    private var chapters: List<Chapter> = emptyList()
    private var pages: List<PageItem> = emptyList()
    private var currentPage: Int = 0
    private var loading = true

    private lateinit var btnReaderBack: Button
    private lateinit var tvReaderTitle: TextView
    private lateinit var tvReaderPageInfo: TextView
    private lateinit var tvReaderChapter: TextView
    private lateinit var scrollPage: ScrollView
    private lateinit var tvPageText: TextView
    private lateinit var btnPrevPage: Button
    private lateinit var btnNextPage: Button
    private lateinit var btnReadFromPage: Button
    private lateinit var btnReaderPlayPause: Button
    private lateinit var btnReaderStop: Button
    private lateinit var btnReaderPrevChapter: Button
    private lateinit var btnReaderNextChapter: Button
    private lateinit var btnReaderFloat: Button

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updatePlayButton()
        }
    }

    private lateinit var gestureDetector: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reader)

        uriStr = intent.getStringExtra("uri") ?: ""
        bookTitle = intent.getStringExtra("title") ?: "未选择小说"

        if (uriStr.isBlank()) {
            Toast.makeText(this, "缺少书籍文件", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        bindViews()
        setupListeners()
        setupGesture()
        loadBook()
    }

    private fun bindViews() {
        btnReaderBack = findViewById(R.id.btnReaderBack)
        tvReaderTitle = findViewById(R.id.tvReaderTitle)
        tvReaderPageInfo = findViewById(R.id.tvReaderPageInfo)
        tvReaderChapter = findViewById(R.id.tvReaderChapter)
        scrollPage = findViewById(R.id.scrollPage)
        tvPageText = findViewById(R.id.tvPageText)
        btnPrevPage = findViewById(R.id.btnPrevPage)
        btnNextPage = findViewById(R.id.btnNextPage)
        btnReadFromPage = findViewById(R.id.btnReadFromPage)
        btnReaderPlayPause = findViewById(R.id.btnReaderPlayPause)
        btnReaderStop = findViewById(R.id.btnReaderStop)
        btnReaderPrevChapter = findViewById(R.id.btnReaderPrevChapter)
        btnReaderNextChapter = findViewById(R.id.btnReaderNextChapter)
        btnReaderFloat = findViewById(R.id.btnReaderFloat)
    }

    private fun setupListeners() {
        btnReaderBack.setOnClickListener { finish() }
        btnPrevPage.setOnClickListener { prevPage() }
        btnNextPage.setOnClickListener { nextPage() }
        btnReadFromPage.setOnClickListener { readFromCurrentPage() }
        btnReaderPlayPause.setOnClickListener { togglePlayPause() }
        btnReaderStop.setOnClickListener {
            if (AppState.serviceRunning) {
                val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_STOP)
                startService(i)
                Toast.makeText(this, "已停止朗读", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "当前未在朗读", Toast.LENGTH_SHORT).show()
            }
        }
        btnReaderPrevChapter.setOnClickListener { jumpChapter(-1) }
        btnReaderNextChapter.setOnClickListener { jumpChapter(1) }
        btnReaderFloat.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "请先在首页允许悬浮窗权限", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_TOGGLE_FLOAT)
            ContextCompat.startForegroundService(this, i)
        }
    }

    private fun setupGesture() {
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = false

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent?,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null || e2 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dx) > abs(dy) && abs(velocityX) > 800 && abs(dx) > 60) {
                    if (dx < 0) nextPage() else prevPage()
                    return true
                }
                return false
            }
        })

        scrollPage.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            false
        }
    }

    private fun loadBook() {
        loading = true
        tvPageText.text = "正在加载小说…"
        tvReaderTitle.text = bookTitle
        tvReaderPageInfo.text = "加载中"

        val cached = if (AppState.bookUri == uriStr && AppState.chapters.isNotEmpty()) {
            AppState.chapters
        } else {
            null
        }

        if (cached != null) {
            chapters = cached
            pages = BookParser.paginate(cached)
            loading = false
            initPageAndRender()
            return
        }

        ioExecutor.execute {
            try {
                val bytes = contentResolver.openInputStream(Uri.parse(uriStr))?.use { it.readBytes() }
                    ?: throw IllegalStateException("无法打开文件")
                val text = BookParser.decodeBytes(bytes)
                val parsed = BookParser.parseChapters(text)
                val paged = BookParser.paginate(parsed)
                mainHandler.post {
                    if (isDestroyed) return@post
                    chapters = parsed
                    pages = paged
                    loading = false
                    initPageAndRender()
                }
            } catch (e: Exception) {
                mainHandler.post {
                    if (isDestroyed) return@post
                    loading = false
                    tvPageText.text = "加载失败：${e.message ?: "未知错误"}"
                    tvReaderPageInfo.text = "加载失败"
                    Toast.makeText(this, "加载失败", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun initPageAndRender() {
        if (pages.isEmpty()) {
            tvPageText.text = "文件内容为空或无法分页"
            tvReaderPageInfo.text = "0/0"
            updatePageButtons()
            return
        }

        val bookItem = BookStore.load(this).firstOrNull { it.uri == uriStr }
        var target = 0
        if (bookItem != null) {
            val bySentence = pages.indexOfFirst {
                it.chapterIndex == bookItem.chapter &&
                    bookItem.sentence >= it.startSentence &&
                    bookItem.sentence < it.endSentence
            }
            target = when {
                bySentence >= 0 -> bySentence
                bookItem.page in pages.indices -> bookItem.page
                else -> 0
            }
        }
        currentPage = target.coerceIn(0, pages.size - 1)
        renderPage()
    }

    private fun renderPage() {
        if (pages.isEmpty()) return
        val p = pages[currentPage]
        tvReaderTitle.text = bookTitle
        tvReaderChapter.text = "第 ${p.chapterIndex + 1}/${chapters.size} 章 · ${p.chapterTitle}"
        tvReaderPageInfo.text = "第 ${currentPage + 1}/${pages.size} 页"
        tvPageText.text = p.text
        scrollPage.scrollTo(0, 0)
        updatePageButtons()
        updatePlayButton()

        BookStore.updateProgress(this, uriStr, p.chapterIndex, p.startSentence, currentPage)
    }

    private fun updatePageButtons() {
        btnPrevPage.isEnabled = currentPage > 0
        btnNextPage.isEnabled = currentPage + 1 < pages.size
        btnPrevPage.alpha = if (btnPrevPage.isEnabled) 1f else 0.4f
        btnNextPage.alpha = if (btnNextPage.isEnabled) 1f else 0.4f

        val curCh = pages.getOrNull(currentPage)?.chapterIndex ?: 0
        val hasPrevCh = pages.any { it.chapterIndex < curCh }
        val hasNextCh = pages.any { it.chapterIndex > curCh }
        btnReaderPrevChapter.isEnabled = hasPrevCh
        btnReaderNextChapter.isEnabled = hasNextCh
        btnReaderPrevChapter.alpha = if (hasPrevCh) 1f else 0.4f
        btnReaderNextChapter.alpha = if (hasNextCh) 1f else 0.4f
    }

    private fun prevPage() {
        if (loading || pages.isEmpty()) return
        if (currentPage > 0) {
            currentPage--
            renderPage()
        } else {
            Toast.makeText(this, "已经是第一页", Toast.LENGTH_SHORT).show()
        }
    }

    private fun nextPage() {
        if (loading || pages.isEmpty()) return
        if (currentPage + 1 < pages.size) {
            currentPage++
            renderPage()
        } else {
            Toast.makeText(this, "已经是最后一页", Toast.LENGTH_SHORT).show()
        }
    }

    private fun jumpChapter(delta: Int) {
        if (loading || pages.isEmpty()) return
        val curCh = pages[currentPage].chapterIndex
        val targetCh = curCh + delta
        val idx = pages.indexOfFirst { it.chapterIndex == targetCh }
        if (idx >= 0) {
            currentPage = idx
            renderPage()
        } else {
            Toast.makeText(
                this,
                if (delta < 0) "已经是第一章" else "已经是最后一章",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun readFromCurrentPage() {
        if (loading || pages.isEmpty()) {
            Toast.makeText(this, "小说还在加载，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "建议允许悬浮窗权限以显示桌面字幕", Toast.LENGTH_SHORT).show()
        }
        val p = pages[currentPage]
        val i = Intent(this, TtsService::class.java).apply {
            action = TtsService.ACTION_LOAD_URI
            putExtra("uri", uriStr)
            putExtra("autoPlay", true)
            putExtra("chapter", p.chapterIndex)
            putExtra("sentence", p.startSentence)
        }
        ContextCompat.startForegroundService(this, i)
        Toast.makeText(this, "从当前页开始朗读", Toast.LENGTH_SHORT).show()
    }

    private fun togglePlayPause() {
        val sameBook = AppState.bookUri == uriStr && AppState.chapters.isNotEmpty()
        if (sameBook) {
            when {
                AppState.isPlaying -> {
                    val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_PAUSE)
                    startService(i)
                }
                AppState.isPaused -> {
                    val i = Intent(this, TtsService::class.java).setAction(TtsService.ACTION_RESUME)
                    startService(i)
                }
                else -> readFromCurrentPage()
            }
        } else {
            readFromCurrentPage()
        }
    }

    private fun updatePlayButton() {
        val sameBook = AppState.bookUri == uriStr && AppState.chapters.isNotEmpty()
        btnReaderPlayPause.text = when {
            sameBook && AppState.isPlaying -> "暂停"
            sameBook && AppState.isPaused -> "继续"
            else -> "朗读"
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
        updatePlayButton()
    }

    override fun onStop() {
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        super.onStop()
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }
}