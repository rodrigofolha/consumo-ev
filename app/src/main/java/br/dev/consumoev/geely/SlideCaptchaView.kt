package br.dev.consumoev.geely

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View

/** Desenha o fundo do desafio e a peça deslocada [offsetPx] pixels (na escala da imagem). */
class SlideCaptchaView(context: Context) : View(context) {
    private var bg: Bitmap? = null
    private var slice: Bitmap? = null
    private var sliceY = 0
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    var offsetPx: Float = 0f
        set(value) {
            field = value
            invalidate()
        }

    /** Maior deslocamento possível, em pixels da imagem. */
    val maxOffsetPx: Int
        get() {
            val b = bg ?: return 0
            val s = slice ?: return b.width
            return (b.width - s.width).coerceAtLeast(1)
        }

    fun setImages(background: Bitmap, piece: Bitmap, ypos: Int) {
        bg = background
        slice = piece
        sliceY = when {
            piece.height >= background.height * 0.9 -> 0
            ypos >= 0 -> ypos
            else -> (background.height - piece.height) / 2
        }
        offsetPx = 0f
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val b = bg
        val h = if (b != null && b.width > 0) w * b.height / b.width else w / 2
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = bg ?: return
        val scale = width.toFloat() / b.width
        canvas.drawBitmap(b, Rect(0, 0, b.width, b.height), RectF(0f, 0f, width.toFloat(), b.height * scale), paint)
        val s = slice ?: return
        val left = offsetPx * scale
        val top = sliceY * scale
        canvas.drawBitmap(s, Rect(0, 0, s.width, s.height), RectF(left, top, left + s.width * scale, top + s.height * scale), paint)
    }
}
