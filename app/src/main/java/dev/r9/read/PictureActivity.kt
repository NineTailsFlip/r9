package dev.r9.read

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.r9.store.Pictures
import life.furrer.nine.core.ui.HintBar
import life.furrer.nine.core.ui.NineActivity
import life.furrer.nine.core.ui.Palette

/** A picture on the whole screen, fitted to it; OK zooms in (×2, ×3, ×4 the fitted size) and
 *  `0` back out, and the D-pad moves around a zoomed one — enough to read a Phoronix benchmark
 *  chart on a 240-pixel screen. Not zoomed, Left/Right go to the article's other pictures. */
class PictureActivity : NineActivity() {

    private var urls: List<String> = emptyList()
    private var fallbacks: List<String> = emptyList()
    private var index = 0
    private var token = 0
    private lateinit var view: ZoomView
    private lateinit var label: TextView
    private lateinit var hintBar: HintBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        urls = intent.getStringArrayListExtra(EXTRA_URLS).orEmpty()
        fallbacks = intent.getStringArrayListExtra(EXTRA_FALLBACKS).orEmpty()
        index = (savedInstanceState?.getInt(EXTRA_INDEX) ?: intent.getIntExtra(EXTRA_INDEX, 0)).coerceIn(0, (urls.size - 1).coerceAtLeast(0))
        if (urls.isEmpty()) {
            finish()
            return
        }
        view = ZoomView(this)
        label = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Palette.GRAY_DIM)
        }
        hintBar = HintBar(this)
        val area = FrameLayout(this).apply {
            setBackgroundColor(Palette.BLACK)
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Palette.BLACK)
                addView(area, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(hintBar)
            },
        )
        view.post { show() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_INDEX, index)
    }

    private fun show() {
        val t = ++token
        view.setBitmap(null)
        label.text = "Loading…"
        label.visibility = View.VISIBLE
        updateHint()
        // Up to four times the screen, for zooming in.
        val maxW = (view.width * 4).coerceIn(480, MAX_DECODE)
        val maxH = (view.height * 4).coerceIn(480, MAX_DECODE)
        Pictures.load(this, urls[index], maxW, maxH, allowNetwork = true) { bitmap ->
            if (t != token || isDestroyed) return@load
            val fallback = fallbacks.getOrNull(index)
            if (bitmap == null && fallback != null && fallback != urls[index]) {
                Pictures.load(this, fallback, maxW, maxH, allowNetwork = true) { second -> if (t == token && !isDestroyed) shown(second) }
            } else {
                shown(bitmap)
            }
        }
    }

    private fun shown(bitmap: Bitmap?) {
        view.setBitmap(bitmap)
        label.text = if (bitmap == null) "Couldn't load the picture" else ""
        label.visibility = if (bitmap == null) View.VISIBLE else View.GONE
        updateHint()
    }

    private fun updateHint() {
        val position = if (urls.size > 1) "${index + 1}/${urls.size} · " else ""
        hintBar.setText(if (view.zoom > 1) "${position}ok zoom · 0 out · d-pad move" else "${position}ok zoom · ‹ › pictures · back")
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val repeat = event.repeatCount > 0
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_5 -> if (!repeat) view.zoomBy(1)
            KeyEvent.KEYCODE_0 -> if (!repeat) view.zoomBy(-1)
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_2 -> view.pan(0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_8 -> view.pan(0, 1)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_4 -> if (view.zoom > 1) view.pan(-1, 0) else if (!repeat) step(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_6 -> if (view.zoom > 1) view.pan(1, 0) else if (!repeat) step(1)
            KeyEvent.KEYCODE_BACK -> if (!repeat) finish()
            else -> return super.onKeyDown(keyCode, event)
        }
        updateHint()
        return true
    }

    private fun step(direction: Int) {
        val next = index + direction
        if (next !in urls.indices) return
        index = next
        show()
    }

    /** Draws a bitmap fitted to the view, times [zoom], at an offset the D-pad moves. */
    private class ZoomView(context: Context) : View(context) {
        private var bitmap: Bitmap? = null
        var zoom = 1
            private set
        private var cx = 0.5f
        private var cy = 0.5f
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val matrix = Matrix()

        fun setBitmap(b: Bitmap?) {
            bitmap = b
            zoom = 1
            cx = 0.5f
            cy = 0.5f
            invalidate()
        }

        fun zoomBy(step: Int) {
            zoom = (zoom + step).coerceIn(1, 4)
            clamp()
            invalidate()
        }

        fun pan(dx: Int, dy: Int) {
            val b = bitmap ?: return
            val (w, h) = drawnSize(b)
            if (dx != 0 && w > width) cx += dx * (width / 3f) / w
            if (dy != 0 && h > height) cy += dy * (height / 3f) / h
            clamp()
            invalidate()
        }

        private fun drawnSize(b: Bitmap): Pair<Float, Float> {
            val fit = minOf(width.toFloat() / b.width, height.toFloat() / b.height)
            return b.width * fit * zoom to b.height * fit * zoom
        }

        /** The centre stays where the picture still covers the view. */
        private fun clamp() {
            val b = bitmap ?: return
            val (w, h) = drawnSize(b)
            val halfX = if (w > width) width / 2f / w else 0.5f
            val halfY = if (h > height) height / 2f / h else 0.5f
            cx = cx.coerceIn(halfX, 1 - halfX)
            cy = cy.coerceIn(halfY, 1 - halfY)
        }

        override fun onDraw(canvas: Canvas) {
            val b = bitmap ?: return
            val fit = minOf(width.toFloat() / b.width, height.toFloat() / b.height) * zoom
            val w = b.width * fit
            val h = b.height * fit
            matrix.reset()
            matrix.postScale(fit, fit)
            matrix.postTranslate(width / 2f - cx * w, height / 2f - cy * h)
            canvas.drawBitmap(b, matrix, paint)
        }
    }

    companion object {
        private const val EXTRA_URLS = "urls"
        private const val EXTRA_FALLBACKS = "fallbacks"
        private const val EXTRA_INDEX = "index"
        private const val MAX_DECODE = 2048

        /** [urls] the pictures to show (the bigger copies where pages link them), [fallbacks]
         *  the ones in the article, used when a bigger one can't be had. */
        fun intentFor(context: Context, urls: List<String>, fallbacks: List<String>, index: Int): Intent =
            Intent(context, PictureActivity::class.java)
                .putStringArrayListExtra(EXTRA_URLS, ArrayList(urls))
                .putStringArrayListExtra(EXTRA_FALLBACKS, ArrayList(fallbacks))
                .putExtra(EXTRA_INDEX, index)
    }
}
