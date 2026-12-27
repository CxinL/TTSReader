package com.example.ttsreader

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class ChapterListActivity : AppCompatActivity() {

    private lateinit var listView: ListView
    private lateinit var tvCount: TextView
    private lateinit var adapter: ChapterAdapter

    private var chapters: List<Chapter> = emptyList()
    private var currentChapter: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_chapter_list)

        chapters = ChapterBridge.chapters
        currentChapter = ChapterBridge.currentChapter
        val bookTitle = ChapterBridge.bookTitle.ifBlank { "章节目录" }

        findViewById<Button>(R.id.btnChapterBack).setOnClickListener { finish() }
        findViewById<TextView>(R.id.tvChapterListTitle).text = "$bookTitle · 目录"
        tvCount = findViewById(R.id.tvChapterCount)
        tvCount.text = "共 ${chapters.size} 章"

        listView = findViewById(R.id.lvChapters)
        adapter = ChapterAdapter()
        listView.adapter = adapter

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in chapters.indices) {
                val data = Intent()
                data.putExtra("chapterIndex", position)
                setResult(RESULT_OK, data)
                finish()
            }
        }

        if (chapters.isNotEmpty() && currentChapter in chapters.indices) {
            val target = (currentChapter - 2).coerceAtLeast(0)
            listView.post {
                listView.setSelection(target)
            }
        }
    }

    private inner class ChapterAdapter : BaseAdapter() {
        override fun getCount(): Int = chapters.size
        override fun getItem(position: Int): Any = chapters[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val density = resources.displayMetrics.density
            val isNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            val normalColor = if (isNight) 0xFFDDDDDD.toInt() else 0xFF222222.toInt()
            val subColor = if (isNight) 0xFF999999.toInt() else 0xFF888888.toInt()
            val accent = if (isNight) 0xFF7FB3FF.toInt() else 0xFF4F6BED.toInt()

            val root = (convertView as? LinearLayout) ?: LinearLayout(this@ChapterListActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    (12 * density).toInt(),
                    (10 * density).toInt(),
                    (12 * density).toInt(),
                    (10 * density).toInt()
                )
            }
            root.removeAllViews()

            val ch = chapters[position]
            val isCurrent = position == currentChapter

            val indexTv = TextView(this@ChapterListActivity).apply {
                text = "${position + 1}"
                textSize = 12f
                gravity = Gravity.CENTER
                width = (40 * density).toInt()
                setTextColor(if (isCurrent) accent else subColor)
            }

            val titleTv = TextView(this@ChapterListActivity).apply {
                text = ch.title
                textSize = 15f
                maxLines = 2
                setTextColor(if (isCurrent) accent else normalColor)
                setTypeface(typeface, if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                )
            }

            root.addView(indexTv)
            root.addView(titleTv)
            return root
        }
    }
}

object ChapterBridge {
    var chapters: List<Chapter> = emptyList()
    var currentChapter: Int = 0
    var bookTitle: String = ""
}