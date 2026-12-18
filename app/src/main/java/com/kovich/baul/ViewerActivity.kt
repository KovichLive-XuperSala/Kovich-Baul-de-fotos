package com.kovich.baul

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Bundle
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.MediaController
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.min

class ViewerActivity : Activity() {
    private lateinit var paths: ArrayList<String>
    private var index = 0
    private var scale = 1f

    private lateinit var root: FrameLayout
    private lateinit var image: ImageView
    private lateinit var surface: SurfaceView
    private lateinit var title: TextView
    private lateinit var msg: TextView
    private lateinit var mc: MediaController
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestures: GestureDetector

    private var mp: MediaPlayer? = null
    private var src: MediaDataSource? = null
    private var surfaceReady = false
    private var pendingVideo: File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireUnlocked()) return
        Crypto.init(this)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        paths = intent.getStringArrayListExtra("paths") ?: arrayListOf()
        index = intent.getIntExtra("index", 0)
        if (paths.isEmpty()) { finish(); return }
        index = index.coerceIn(0, paths.size - 1)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        surface = SurfaceView(this).apply { visibility = View.GONE }
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) {
                surfaceReady = true
                mp?.setDisplay(h)
                if (pendingVideo != null && mp == null) startVideo()
            }
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) {
                surfaceReady = false
                mp?.setDisplay(null)
            }
        })
        mc = MediaController(this)
        mc.setMediaPlayer(object : MediaController.MediaPlayerControl {
            override fun start() { mp?.start() }
            override fun pause() { mp?.pause() }
            override fun getDuration(): Int = mp?.duration ?: 0
            override fun getCurrentPosition(): Int = mp?.currentPosition ?: 0
            override fun seekTo(pos: Int) { mp?.seekTo(pos) }
            override fun isPlaying(): Boolean = mp?.isPlaying ?: false
            override fun getBufferPercentage(): Int = 100
            override fun canPause(): Boolean = true
            override fun canSeekBackward(): Boolean = true
            override fun canSeekForward(): Boolean = true
            override fun getAudioSessionId(): Int = mp?.audioSessionId ?: 0
        })
        mc.setAnchorView(root)

        msg = TextView(this).apply {
            setTextColor(Color.WHITE); gravity = Gravity.CENTER; visibility = View.GONE
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 12f
            setBackgroundColor(0x66000000)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            maxWidth = resources.displayMetrics.widthPixels - dp(120)
        }
        fun navBtn(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t; setTextColor(Color.WHITE); setBackgroundColor(0x66000000)
            setOnClickListener { onClick() }
        }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        root.addView(surface, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        root.addView(msg, FrameLayout.LayoutParams(-1, -1))
        root.addView(title, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))
        root.addView(navBtn("✕") { finish() },
            FrameLayout.LayoutParams(dp(56), dp(44), Gravity.TOP or Gravity.END))
        root.addView(navBtn("🗑") { confirmDelete() },
            FrameLayout.LayoutParams(dp(56), dp(44), Gravity.TOP or Gravity.END).apply { rightMargin = dp(56) })
        root.addView(navBtn("◀") { go(-1) },
            FrameLayout.LayoutParams(dp(48), dp(72), Gravity.START or Gravity.CENTER_VERTICAL))
        root.addView(navBtn("▶") { go(1) },
            FrameLayout.LayoutParams(dp(48), dp(72), Gravity.END or Gravity.CENTER_VERTICAL))
        setContentView(root)
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            mp?.let { if (it.videoWidth > 0) fitSurface(it.videoWidth, it.videoHeight) }
        }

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
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (surface.visibility == View.VISIBLE) {
                    if (mc.isShowing) mc.hide() else mc.show(3000)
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
        if (::gestures.isInitialized) {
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

    private fun releasePlayer() {
        if (::mc.isInitialized) mc.hide()
        try { mp?.release() } catch (e: Exception) { }
        mp = null
        try { src?.close() } catch (e: Exception) { }
        src = null
    }

    private fun fitSurface(w: Int, h: Int) {
        val cw = root.width
        val ch = root.height
        if (w <= 0 || h <= 0 || cw <= 0 || ch <= 0) return
        val s = min(cw.toFloat() / w, ch.toFloat() / h)
        surface.layoutParams = FrameLayout.LayoutParams((w * s).toInt(), (h * s).toInt(), Gravity.CENTER)
    }

    private fun startVideo() {
        val f = pendingVideo ?: return
        pendingVideo = null
        releasePlayer()
        try {
            val ds = Vault.open(f)
            src = ds
            val p = MediaPlayer()
            mp = p
            p.setDataSource(ds)
            p.setDisplay(surface.holder)
            p.setOnVideoSizeChangedListener { _, w, h -> fitSurface(w, h) }
            p.setOnPreparedListener { it.start(); root.post { mc.show(3000) } }
            p.setOnErrorListener { _, _, _ -> showMsg("No se pudo reproducir este video"); true }
            p.prepareAsync()
        } catch (e: NoKeyException) {
            showMsg("Falta la llave de este archivo.\nUsa Baúl > Importar llave.")
        } catch (e: Exception) {
            showMsg("No se pudo abrir este video")
        }
    }

    private fun show() {
        val f = File(paths[index])
        title.text = "${index + 1}/${paths.size}  ${f.name}"
        scale = 1f; applyScale()
        msg.visibility = View.GONE
        releasePlayer()
        if (f.name.endsWith(".video")) {
            image.visibility = View.GONE
            val wasVisible = surface.visibility == View.VISIBLE
            surface.visibility = View.VISIBLE
            pendingVideo = f
            if (wasVisible && surfaceReady) startVideo()
        } else {
            pendingVideo = null
            surface.visibility = View.GONE
            image.visibility = View.VISIBLE
            image.setImageDrawable(null)
            val mine = index
            Thread {
                try {
                    val bytes = Vault.open(f).use { Vault.readAll(it) }
                    val d = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { dec, info, _ ->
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
                } catch (e: NoKeyException) {
                    runOnUiThread { if (mine == index) showMsg("Falta la llave de este archivo.\nUsa Baúl > Importar llave.") }
                } catch (e: Throwable) {
                    runOnUiThread { if (mine == index) showMsg("No se puede mostrar este formato") }
                }
            }.start()
        }
    }

    private fun confirmDelete() {
        AlertDialog.Builder(this)
            .setMessage("¿Eliminar este archivo del baúl? No se puede recuperar.")
            .setPositiveButton("Eliminar") { _, _ -> deleteCurrent() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun deleteCurrent() {
        releasePlayer()
        val f = File(paths[index])
        Thumbs.delete(this, f)
        if (!f.delete()) {
            Toast.makeText(this, "No se pudo eliminar", Toast.LENGTH_SHORT).show()
            show()
            return
        }
        setResult(RESULT_OK)
        paths.removeAt(index)
        if (paths.isEmpty()) { finish(); return }
        if (index >= paths.size) index = paths.size - 1
        show()
    }

    override fun onPause() {
        super.onPause()
        if (::mc.isInitialized) mc.hide()
        mp?.let { try { if (it.isPlaying) it.pause() } catch (e: Exception) { } }
    }

    override fun onDestroy() {
        super.onDestroy()
        releasePlayer()
    }
}
