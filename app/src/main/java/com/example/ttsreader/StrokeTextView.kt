package com.example.ttsreader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatTextView

class StrokeTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatTextView(context, attrs, defStyleAttr) {

    var strokeWidthPx: Float = 0f
        set(value) {
            field = value
            invalidate()
        }

    var strokeColor: Int = 0xFF000000.toInt()
        set(value) {
            field = value
            invalidate()
        }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    override fun onDraw(canvas: Canvas) {
        if (strokeWidthPx > 0f) {
            strokePaint.textSize = textSize
            strokePaint.typeface = typeface
            strokePaint.color = strokeColor
            strokePaint.strokeWidth = strokeWidthPx

            val layout = layout
            if (layout != null) {
                val text = text.toString()
                val paint = paint
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = strokeWidthPx
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                val oldColor = paint.color
                paint.color = strokeColor
                val canvasRestore = canvas.save()
                layout.draw(canvas)
                canvas.restoreToCount(canvasRestore)
                paint.color = oldColor
                paint.style = Paint.Style.FILL
            }
        }
        super.onDraw(canvas)
    }
}