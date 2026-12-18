package com.kovich.baul

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ThumbnailUtils
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class VaultActivity : Activity() {
    private val files = ArrayList<File>()
    private val selected = LinkedHashSet<String>()
    private val cache = LruCache<String, Bitmap>(150)
    private val pool = Executors.newFixedThreadPool(3)
    private lateinit var status: TextView
    private lateinit var btnRestore: Button
    private var cell = 300
    private var busy = false

    private fun label(f: File): String {
        val base = f.name.substringBeforeLast('.')
        val ext = base.split('_').drop(2).joinToString("_")
        return (if (f.name.endsWith(".video")) "▶ " else "") + ext
    }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = files.size
        override fun getItem(p: Int) = files[p]
        override fun getItemId(p: Int) = p.toLong()

        override fun getView(p: Int, convertView: View?, parent: ViewGroup?): View {
            val fl = (convertView as? FrameLayout) ?: FrameLayout(this@VaultActivity).apply {
                layoutParams = AbsListView.LayoutParams(-1, cell)
                setBackgroundColor(Color.LTGRAY)
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    FrameLayout.LayoutParams(-1, -1))
                addView(TextView(context).apply {
                    textSize = 11f; setTextColor(Color.WHITE); setBackgroundColor(0x88000000.toInt())
                }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
                addView(TextView(context).apply {
                    text = "✓"; textSize = 22f; setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER; setBackgroundColor(0x884488FF.toInt()); visibility = View.GONE
                }, FrameLayout.LayoutParams(-1, -1))
            }
            val f = files[p]
            val iv = fl.getChildAt(0) as ImageView
            (fl.getChildAt(1) as TextView).text = label(f)
            fl.getChildAt(2).visibility = if (selected.contains(f.name)) View.VISIBLE else View.GONE
            iv.tag = f.name
            val c = cache.get(f.name)
            if (c != null) iv.setImageBitmap(c) else {
                iv.setImageBitmap(null)
                pool.execute {
                    val b = thumb(f)
                    if (b != null) {
                        cache.put(f.name, b)
                        runOnUiThread { if (iv.tag == f.name) iv.setImageBitmap(b) }
                    }
                }
            }
            return fl
        }
    }

    private fun thumb(f: File): Bitmap? = try {
        if (f.name.endsWith(".video")) ThumbnailUtils.createVideoThumbnail(f, Size(256, 256), null)
        else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            var s = 1
            while (o.outWidth / s > 512) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        }
    } catch (e: Exception) { null }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireUnlocked()) return
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        cell = resources.displayMetrics.widthPixels / 3

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        status = TextView(this).apply { setPadding(dp(12), dp(12), dp(12), dp(4)) }
        val grid = GridView(this).apply {
            numColumns = 3; horizontalSpacing = 2; verticalSpacing = 2
            adapter = this@VaultActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                if (selected.isEmpty()) {
                    startActivity(Intent(this@VaultActivity, ViewerActivity::class.java)
                        .putStringArrayListExtra("paths", ArrayList(files.map { it.path }))
                        .putExtra("index", pos))
                } else this@VaultActivity.toggleSel(pos)
            }
            setOnItemLongClickListener { _, _, pos, _ -> this@VaultActivity.toggleSel(pos); true }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val bAll = Button(this).apply {
            text = "Todo"; textSize = 12f
            setOnClickListener { files.forEach { selected.add(it.name) }; adapter.notifyDataSetChanged(); refresh() }
        }
        val bNone = Button(this).apply {
            text = "Ninguno"; textSize = 12f
            setOnClickListener { selected.clear(); adapter.notifyDataSetChanged(); refresh() }
        }
        val bBack = Button(this).apply { text = "Volver"; textSize = 12f; setOnClickListener { finish() } }
        btnRestore = Button(this).apply {
            text = "Sacar (0)"; textSize = 12f
            setOnClickListener { confirm() }
        }
        for (b in listOf(bAll, bNone, bBack, btnRestore)) bar.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        load()
    }

    private fun toggleSel(pos: Int) {
        val n = files[pos].name
        if (!selected.remove(n)) selected.add(n)
        adapter.notifyDataSetChanged(); refresh()
    }

    private fun load() {
        val dir = Util.ensureVault()
        files.clear()
        dir.listFiles { f -> f.isFile && (f.name.endsWith(".foto") || f.name.endsWith(".video")) }
            ?.sortedByDescending { it.name }?.let { files.addAll(it) }
        adapter.notifyDataSetChanged()
        refresh()
    }

    private fun refresh() {
        btnRestore.text = "Sacar (${selected.size})"
        status.text = "Baúl: ${files.size} archivos · ${selected.size} seleccionados\nToca para ver · mantén para seleccionar"
    }

    private fun confirm() {
        if (selected.isEmpty() || busy) return
        AlertDialog.Builder(this)
            .setMessage("¿Sacar ${selected.size} archivos del baúl? Volverán a la galería (Pictures/Restaurado o Movies/Restaurado).")
            .setPositiveButton("Sacar") { _, _ -> restore() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun restore() {
        val list = files.filter { selected.contains(it.name) }
        busy = true
        Thread {
            var ok = 0; var fail = 0
            for ((i, f) in list.withIndex()) {
                try {
                    val parts = f.name.substringBeforeLast('.').split('_')
                    val ds = parts[0]; val ser = parts[1]
                    val ext = parts.drop(2).joinToString("_")
                    val video = f.name.endsWith(".video")
                    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase(Locale.ROOT))
                        ?: if (video) "video/$ext" else "image/$ext"
                    val coll = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    val v = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, "${ds}_$ser.$ext")
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, if (video) "Movies/Restaurado" else "Pictures/Restaurado")
                        put(MediaStore.MediaColumns.DATE_TAKEN, f.lastModified())
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(coll, v)!!
                    contentResolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                    val v2 = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    contentResolver.update(uri, v2, null, null)
                    f.delete()
                    ok++
                } catch (e: Exception) { fail++ }
                runOnUiThread { status.text = "Sacando ${i + 1}/${list.size}…" }
            }
            runOnUiThread {
                busy = false; selected.clear(); cache.evictAll(); load()
                status.text = "Listo: $ok restaurados" + if (fail > 0) ", $fail fallaron" else ""
            }
        }.start()
    }
}
