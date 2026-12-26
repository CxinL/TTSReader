package com.example.ttsreader

import android.content.Context
import android.content.SharedPreferences

data class Chapter(
    val title: String,
    val sentences: List<String>
)

data class FloatTheme(
    val name: String,
    val bgColor: Int,
    val textCurrent: Int,
    val textNext: Int,
    val textNext2: Int,
    val accent: Int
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
    var floatLocked: Boolean = false
    var lineCount: Int = 2
    var floatFontSize: Int = 16
    var floatAlphaPercent: Int = 85
    var floatWidthDp: Int = 280
    var floatThemeIndex: Int = 0
    var floatX: Int = -1
    var floatY: Int = -1

    var darkMode: Boolean? = null
    var timerEndAt: Long = 0L

    val floatThemes = listOf(
        FloatTheme(
            "经典黑",
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFCCCCCC.toInt(),
            0xFF999999.toInt(),
            0xFF4F6BED.toInt()
        ),
        FloatTheme(
            "深邃蓝",
            0xFF0D1B3E.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFB8D0FF.toInt(),
            0xFF7E9FD6.toInt(),
            0xFF7FB3FF.toInt()
        ),
        FloatTheme(
            "暖纸",
            0xFF2A2118.toInt(),
            0xFFF5E6D3.toInt(),
            0xFFD4BFA5.toInt(),
            0xFFA8957E.toInt(),
            0xFFE8B87A.toInt()
        ),
        FloatTheme(
            "浅色磨砂",
            0xFFF5F5F5.toInt(),
            0xFF1A1A1A.toInt(),
            0xFF444444.toInt(),
            0xFF777777.toInt(),
            0xFF3B55D9.toInt()
        )
    )

    fun currentChapter(): Chapter? = chapters.getOrNull(chapterIndex)

    fun currentSentence(): String =
        currentChapter()?.sentences?.getOrNull(sentenceIndex) ?: ""

    fun nextSentence(): String {
        val ch = currentChapter() ?: return ""
        if (sentenceIndex + 1 < ch.sentences.size) {
            return ch.sentences[sentenceIndex + 1]
        }
        val nextCh = chapters.getOrNull(chapterIndex + 1) ?: return ""
        return nextCh.sentences.firstOrNull() ?: ""
    }

    fun nextNextSentence(): String {
        val ch = currentChapter() ?: return ""
        if (sentenceIndex + 2 < ch.sentences.size) {
            return ch.sentences[sentenceIndex + 2]
        }
        val nextCh = chapters.getOrNull(chapterIndex + 1) ?: return ""
        if (sentenceIndex + 1 == ch.sentences.size) {
            return nextCh.sentences.getOrNull(1) ?: ""
        }
        return nextCh.sentences.firstOrNull() ?: ""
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
        AppState.lineCount = p.getInt("lineCount", 2)
        AppState.floatFontSize = p.getInt("floatFontSize", 16)
        AppState.floatAlphaPercent = p.getInt("floatAlphaPercent", 85)
        AppState.floatWidthDp = p.getInt("floatWidthDp", 280)
        AppState.floatThemeIndex = p.getInt("floatThemeIndex", 0)
        AppState.floatX = p.getInt("floatX", -1)
        AppState.floatY = p.getInt("floatY", -1)
        AppState.floatLocked = p.getBoolean("floatLocked", false)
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
            .putInt("floatFontSize", AppState.floatFontSize)
            .putInt("floatAlphaPercent", AppState.floatAlphaPercent)
            .putInt("floatWidthDp", AppState.floatWidthDp)
            .putInt("floatThemeIndex", AppState.floatThemeIndex)
            .putInt("floatX", AppState.floatX)
            .putInt("floatY", AppState.floatY)
            .putBoolean("floatLocked", AppState.floatLocked)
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
