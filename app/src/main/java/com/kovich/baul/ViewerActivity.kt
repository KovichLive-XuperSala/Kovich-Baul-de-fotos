package com.kovich.baul

import android.app.Activity
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import java.io.File
import kotlin.math.abs

class ViewerActivity : Activity() {
    private lateinit var paths: List<String>
    private var index = 0
    private var scale = 1f

    private lateinit var image: ImageView
    private lateinit var video: VideoView
    private lateinit var title: TextView
    private lateinit var msg: TextView
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestures: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireUnlocked()) return
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        paths = intent.getStringArrayListExtra("paths") ?: arrayListOf()
        index = intent.getIntExtra("index", 0)
        if (paths.isEmpty()) { finish(); return }
        index = index.coerceIn(0, paths.size - 1)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        video = VideoView(this)
        val mc = MediaController(this)
        mc.setAnchorView(video)
        video.setMediaController(mc)
        video.setOnPreparedListener { it.start() }
        video.setOnErrorListener { _, _, _ -> showMsg("No se pudo reproducir este video"); true }
        msg = TextView(this).apply {
            setTextColor(Color.WHITE); gravity = Gravity.CENTER; visibility = View.GONE
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f
            setBackgroundColor(0x66000000)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            maxWidth = resources.displayMetrics.widthPixels - dp(64)
        }
        fun navBtn(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t; setTextColor(Color.WHITE); setBackgroundColor(0x66000000)
            setOnClickListener { onClick() }
        }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        root.addView(video, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(msg, FrameLayout.LayoutParams(-1, -1))
        root.addView(title, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        root.addView(navBtn("✕") { finish() },
            FrameLayout.LayoutParams(dp(56), dp(44), Gravity.TOP or Gravity.END))
        root.addView(navBtn("◀") { go(-1) },
            FrameLayout.LayoutParams(dp(48), dp(72), Gravity.START or Gravity.CENTER_VERTICAL))
        root.addView(navBtn("▶") { go(1) },
            FrameLayout.LayoutParams(dp(48), dp(72), Gravity.END or Gravity.CENTER_VERTICAL))
        setContentView(root)

        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                if (image.visibility == View.VISIBLE) {
                    scale = (scale * d.scaleFactor).coerceIn(1f, 6f)
                    applyScale()
                }
                return true
            }
        })
        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (image.visibility == View.VISIBLE && scale > 1f && !scaleDetector.isInProgress) {
                    val lx = (scale - 1f) * image.width / 2f
                    val ly = (scale - 1f) * image.height / 2f
                    image.translationX = (image.translationX - dx).coerceIn(-lx, lx)
                    image.translationY = (image.translationY - dy).coerceIn(-ly, ly)
                }
                return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (scale <= 1f && abs(vx) > abs(vy) && abs(vx) > 800f) go(if (vx < 0) 1 else -1)
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (image.visibility == View.VISIBLE) {
                    scale = if (scale > 1f) 1f else 2.5f
                    applyScale()
                }
                return true
            }
        })
        show()
    }

    private fun applyScale() {
        image.scaleX = scale; image.scaleY = scale
        if (scale <= 1f) { image.translationX = 0f; image.translationY = 0f }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::scaleDetector.isInitialized) {
            scaleDetector.onTouchEvent(ev)
            gestures.onTouchEvent(ev)
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun go(delta: Int) {
        val n = (index + delta).coerceIn(0, paths.size - 1)
        if (n != index) { index = n; show() }
    }

    private fun showMsg(t: String) { msg.text = t; msg.visibility = View.VISIBLE }

    private fun show() {
        val f = File(paths[index])
        title.text = "${index + 1}/${paths.size}  ${f.name}"
        scale = 1f; applyScale()
        msg.visibility = View.GONE
        video.stopPlayback()
        if (f.name.endsWith(".video")) {
            image.visibility = View.GONE
            video.visibility = View.VISIBLE
            video.setVideoURI(Uri.fromFile(f))
        } else {
            video.visibility = View.GONE
            image.visibility = View.VISIBLE
            image.setImageDrawable(null)
            val mine = index
            Thread {
                try {
                    val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { dec, info, _ ->
                        val w = info.size.width
                        val h = info.size.height
                        val m = maxOf(w, h)
                        if (m > 2400) {
                            val s = 2400f / m
                            dec.setTargetSize((w * s).toInt().coerceAtLeast(1), (h * s).toInt().coerceAtLeast(1))
                        }
                    }
                    runOnUiThread {
                        if (mine == index) {
                            image.setImageDrawable(d)
                            if (d is AnimatedImageDrawable) d.start()
                        }
                    }
                } catch (e: Throwable) {
                    runOnUiThread { if (mine == index) showMsg("No se puede mostrar este formato") }
                }
            }.start()
        }
    }

    override fun onPause() {
        super.onPause()
        if (::video.isInitialized) video.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::video.isInitialized) video.stopPlayback()
    }
}
