package com.example.ttsreader

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

data class Chapter(
    val title: String,
    val sentences: List<String>
)

data class PageItem(
    val chapterIndex: Int,
    val startSentence: Int,
    val endSentence: Int,
    val text: String,
    val chapterTitle: String
)

data class BookItem(
    val uri: String,
    var title: String,
    var chapter: Int,
    var sentence: Int,
    var page: Int,
    val addedAt: Long
)

data class FloatTheme(
    val name: String,
    val bgColor: Int,
    val textCurrent: Int,
    val textNext: Int,
    val textNext2: Int,
    val accent: Int,
    val lightText: Boolean
)

object AppState {
    const val ACTION_STATE_CHANGED = "com.example.ttsreader.STATE_CHANGED"

    var settingsLoaded = false
    var serviceRunning = false

    var ttsEngineLabel: String = "未检测"
    var isTtsReady: Boolean = false
    var isPlaying: Boolean = false
    var isPaused: Boolean = false
    var isParsing: Boolean = false

    var bookUri: String? = null
    var bookTitle: String = "未选择小说"
    var chapters: List<Chapter> = emptyList()
    var chapterIndex: Int = 0
    var sentenceIndex: Int = 0

    var speed: Float = 1.0f
    var pitch: Float = 1.0f

    var floatVisible: Boolean = false
    var floatCollapsed: Boolean = false
    var floatLocked: Boolean = false
    var lineCount: Int = 2
    var showPrevLine: Boolean = false
    var autoFitChars: Boolean = true
    var floatFontSize: Int = 16
    var floatAlphaPercent: Int = 85
    var floatWidthDp: Int = 280
    var floatCornerRadiusDp: Int = 16
    var floatThemeIndex: Int = 0
    var floatX: Int = -1
    var floatY: Int = -1
    var collapsedX: Int = -1
    var collapsedY: Int = -1

    var strokeEnabled: Boolean = false
    var strokeWidthDp: Int = 2

    var darkMode: Boolean? = null
    var timerEndAt: Long = 0L
    var timerMinutes: Int = 0

    val floatThemes = listOf(
        FloatTheme(
            "经典黑",
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFCCCCCC.toInt(),
            0xFF999999.toInt(),
            0xFF4F6BED.toInt(),
            true
        ),
        FloatTheme(
            "深邃蓝",
            0xFF0D1B3E.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFB8D0FF.toInt(),
            0xFF7E9FD6.toInt(),
            0xFF7FB3FF.toInt(),
            true
        ),
        FloatTheme(
            "暖纸",
            0xFF2A2118.toInt(),
            0xFFF5E6D3.toInt(),
            0xFFD4BFA5.toInt(),
            0xFFA8957E.toInt(),
            0xFFE8B87A.toInt(),
            true
        ),
        FloatTheme(
            "浅色磨砂",
            0xFFF5F5F5.toInt(),
            0xFF1A1A1A.toInt(),
            0xFF444444.toInt(),
            0xFF777777.toInt(),
            0xFF3B55D9.toInt(),
            false
        )
    )

    fun currentChapter(): Chapter? = chapters.getOrNull(chapterIndex)

    fun sentenceAtOffset(offset: Int): String {
        if (chapters.isEmpty()) return ""
        var remain = sentenceIndex + offset
        var chIdx = chapterIndex
        if (remain >= 0) {
            while (chIdx < chapters.size) {
                val ch = chapters[chIdx]
                if (remain < ch.sentences.size) {
                    return ch.sentences[remain]
                }
                remain -= ch.sentences.size
                chIdx++
            }
            return ""
        } else {
            while (chIdx >= 0) {
                val ch = chapters[chIdx]
                val idx = remain + ch.sentences.size
                if (idx >= 0) {
                    return ch.sentences[idx]
                }
                remain += ch.sentences.size
                chIdx--
            }
            return ""
        }
    }

    fun currentSentence(): String = sentenceAtOffset(0)
    fun nextSentence(): String = sentenceAtOffset(1)
    fun nextNextSentence(): String = sentenceAtOffset(2)
    fun next3Sentence(): String = sentenceAtOffset(3)
    fun next4Sentence(): String = sentenceAtOffset(4)
    fun prevSentence(): String = sentenceAtOffset(-1)
}

object BookParser {

    fun decodeBytes(bytes: ByteArray): String {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
        }
        return try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            try {
                String(bytes, Charset.forName("GBK"))
            } catch (_: Exception) {
                String(bytes, StandardCharsets.UTF_8)
            }
        }
    }

    fun parseChapters(text: String): List<Chapter> {
        val regex = Regex("(?m)^[ \\t　]*((第[0-9０-９一二三四五六七八九十百千万零两〇]{1,8}[章回节卷集部篇][^\\n\\r]{0,40})|(楔子|序章|前言|尾声|后记|番外)[^\\n\\r]{0,40})\\s*$")
        val matches = regex.findAll(text).toList()
        val chapters = ArrayList<Chapter>()

        if (matches.size >= 2) {
            if (matches.first().range.first > 0) {
                val prefix = text.substring(0, matches.first().range.first).trim()
                if (prefix.isNotEmpty()) {
                    chapters.add(Chapter("前言", splitSentences(prefix)))
                }
            }
            for (i in matches.indices) {
                val start = matches[i].range.last + 1
                val end = if (i + 1 < matches.size) matches[i + 1].range.first else text.length
                val title = matches[i].groupValues[1].trim().ifBlank { "第${i + 1}章" }
                val content = text.substring(start, end).trim()
                val sents = splitSentences(content).ifEmpty { listOf("（本章无正文）") }
                chapters.add(Chapter(title, sents))
            }
        } else {
            val sents = splitSentences(text)
            if (sents.size <= 500) {
                chapters.add(Chapter("正文", sents.ifEmpty { listOf("（文件内容为空）") }))
            } else {
                var idx = 0
                var part = 1
                while (idx < sents.size) {
                    val end = minOf(idx + 300, sents.size)
                    chapters.add(Chapter("第${part}节", sents.subList(idx, end)))
                    idx = end
                    part++
                }
            }
        }
        return chapters
    }

    fun splitSentences(text: String): List<String> {
        val raw = text.split(Regex("(?<=[。！？!?…；;\\n\\r])"))
        val result = ArrayList<String>()
        for (part in raw) {
            val s = part.trim()
            if (s.isEmpty()) continue
            if (s.length <= 600) {
                result.add(s)
            } else {
                var start = 0
                while (start < s.length) {
                    var end = minOf(start + 500, s.length)
                    if (end < s.length) {
                        val lastPunct = s.lastIndexOfAny(
                            charArrayOf('，', ',', '、', ' ', '。', '！', '？', '；', ';'),
                            end - 1
                        )
                        if (lastPunct > start + 100) end = lastPunct + 1
                    }
                    val piece = s.substring(start, end).trim()
                    if (piece.isNotEmpty()) result.add(piece)
                    start = end
                }
            }
        }
        return result
    }

    fun paginate(chapters: List<Chapter>): List<PageItem> {
        val pages = ArrayList<PageItem>()
        chapters.forEachIndexed { ci, ch ->
            val sents = ch.sentences
            if (sents.isEmpty()) return@forEachIndexed
            var start = 0
            while (start < sents.size) {
                val sb = StringBuilder()
                var end = start
                while (end < sents.size) {
                    val s = sents[end]
                    if (sb.isNotEmpty() && sb.length + s.length > 450 && end > start) {
                        break
                    }
                    sb.append(s).append("\n")
                    end++
                }
                if (end == start) end = start + 1
                pages.add(
                    PageItem(
                        chapterIndex = ci,
                        startSentence = start,
                        endSentence = end,
                        text = sb.toString().trim(),
                        chapterTitle = ch.title
                    )
                )
                start = end
            }
        }
        return pages
    }
}

object BookStore {
    private const val KEY_BOOKS = "bookshelf_json"

    private fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences("tts_reader_prefs", Context.MODE_PRIVATE)

    fun load(c: Context): MutableList<BookItem> {
        val raw = sp(c).getString(KEY_BOOKS, null) ?: return mutableListOf()
        val list = mutableListOf<BookItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    BookItem(
                        uri = o.getString("uri"),
                        title = o.optString("title", "未知小说"),
                        chapter = o.optInt("chapter", 0),
                        sentence = o.optInt("sentence", 0),
                        page = o.optInt("page", 0),
                        addedAt = o.optLong("addedAt", 0L)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun save(c: Context, list: List<BookItem>) {
        val arr = JSONArray()
        list.forEach { b ->
            val o = JSONObject()
            o.put("uri", b.uri)
            o.put("title", b.title)
            o.put("chapter", b.chapter)
            o.put("sentence", b.sentence)
            o.put("page", b.page)
            o.put("addedAt", b.addedAt)
            arr.put(o)
        }
        sp(c).edit().putString(KEY_BOOKS, arr.toString()).apply()
    }

    fun addOrUpdate(c: Context, uri: String, title: String): BookItem {
        val list = load(c)
        val existing = list.firstOrNull { it.uri == uri }
        if (existing != null) {
            existing.title = title
            save(c, list)
            return existing
        }
        val item = BookItem(
            uri = uri,
            title = title,
            chapter = 0,
            sentence = 0,
            page = 0,
            addedAt = System.currentTimeMillis()
        )
        list.add(0, item)
        save(c, list)
        return item
    }

    fun updateProgress(
        c: Context,
        uri: String,
        chapter: Int,
        sentence: Int,
        page: Int? = null
    ) {
        val list = load(c)
        val item = list.firstOrNull { it.uri == uri } ?: return
        if (chapter >= 0) item.chapter = chapter
        if (sentence >= 0) item.sentence = sentence
        if (page != null) item.page = page
        save(c, list)
    }

    fun remove(c: Context, uri: String) {
        val list = load(c)
        list.removeAll { it.uri == uri }
        save(c, list)
    }
}

object Prefs {
    private const val NAME = "tts_reader_prefs"

    private fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun loadSettings(c: Context) {
        if (AppState.settingsLoaded) return
        val p = sp(c)
        AppState.speed = p.getFloat("speed", 1.0f)
        AppState.pitch = p.getFloat("pitch", 1.0f)
        AppState.lineCount = p.getInt("lineCount", 2).coerceIn(1, 5)
        AppState.showPrevLine = p.getBoolean("showPrevLine", false)
        AppState.autoFitChars = p.getBoolean("autoFitChars", true)
        AppState.floatFontSize = p.getInt("floatFontSize", 16)
        AppState.floatAlphaPercent = p.getInt("floatAlphaPercent", 85)
        AppState.floatWidthDp = p.getInt("floatWidthDp", 280)
        AppState.floatCornerRadiusDp = p.getInt("floatCornerRadius", 16)
        AppState.floatThemeIndex = p.getInt("floatThemeIndex", 0)
        AppState.floatX = p.getInt("floatX", -1)
        AppState.floatY = p.getInt("floatY", -1)
        AppState.collapsedX = p.getInt("collapsedX", -1)
        AppState.collapsedY = p.getInt("collapsedY", -1)
        AppState.floatLocked = p.getBoolean("floatLocked", false)
        AppState.floatCollapsed = p.getBoolean("floatCollapsed", false)
        AppState.strokeEnabled = p.getBoolean("strokeEnabled", false)
        AppState.strokeWidthDp = p.getInt("strokeWidthDp", 2).coerceIn(1, 6)
        val dm = p.getInt("darkMode", -1)
        AppState.darkMode = if (dm == -1) null else dm == 1
        AppState.bookUri = p.getString("last_uri", null)
        AppState.bookTitle = p.getString("last_title", "未选择小说") ?: "未选择小说"
        AppState.chapterIndex = p.getInt("last_chapter", 0)
        AppState.sentenceIndex = p.getInt("last_sentence", 0)
        AppState.settingsLoaded = true
    }

    fun saveSettings(c: Context) {
        sp(c).edit()
            .putFloat("speed", AppState.speed)
            .putFloat("pitch", AppState.pitch)
            .putInt("lineCount", AppState.lineCount)
            .putBoolean("showPrevLine", AppState.showPrevLine)
            .putBoolean("autoFitChars", AppState.autoFitChars)
            .putInt("floatFontSize", AppState.floatFontSize)
            .putInt("floatAlphaPercent", AppState.floatAlphaPercent)
            .putInt("floatWidthDp", AppState.floatWidthDp)
            .putInt("floatCornerRadius", AppState.floatCornerRadiusDp)
            .putInt("floatThemeIndex", AppState.floatThemeIndex)
            .putInt("floatX", AppState.floatX)
            .putInt("floatY", AppState.floatY)
            .putInt("collapsedX", AppState.collapsedX)
            .putInt("collapsedY", AppState.collapsedY)
            .putBoolean("floatLocked", AppState.floatLocked)
            .putBoolean("floatCollapsed", AppState.floatCollapsed)
            .putBoolean("strokeEnabled", AppState.strokeEnabled)
            .putInt("strokeWidthDp", AppState.strokeWidthDp)
            .apply()
    }

    fun saveTheme(c: Context, dark: Boolean) {
        sp(c).edit().putInt("darkMode", if (dark) 1 else 0).apply()
    }

    fun saveProgress(c: Context, uri: String?, title: String?, chapter: Int, sentence: Int) {
        val editor = sp(c).edit()
        if (uri != null) {
            editor.putString("last_uri", uri)
            editor.putString("progress_${uri.hashCode()}", "$chapter:$sentence")
        }
        if (title != null) editor.putString("last_title", title)
        editor.putInt("last_chapter", chapter)
        editor.putInt("last_sentence", sentence)
        editor.apply()
    }

    fun getProgress(c: Context, uri: String): Pair<Int, Int> {
        val p = sp(c)
        val saved = p.getString("progress_${uri.hashCode()}", null)
        if (!saved.isNullOrBlank()) {
            val parts = saved.split(":")
            val ch = parts.getOrNull(0)?.toIntOrNull() ?: 0
            val st = parts.getOrNull(1)?.toIntOrNull() ?: 0
            return Pair(ch, st)
        }
        if (p.getString("last_uri", null) == uri) {
            return Pair(p.getInt("last_chapter", 0), p.getInt("last_sentence", 0))
        }
        return Pair(0, 0)
    }

    fun getLastUri(c: Context): String? = sp(c).getString("last_uri", null)
}