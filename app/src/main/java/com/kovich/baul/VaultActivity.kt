package com.kovich.baul

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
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
import android.widget.Toast
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.Executors

class VaultActivity : Activity() {
    private val files = ArrayList<File>()      // lo que se muestra (filtrado y ordenado)
    private val all = ArrayList<File>()        // todo lo que hay en el baúl
    private var mode = 1                       // 0 = todo, 1 = fotos, 2 = videos
    private var sortBy = 0                     // 0 = fecha, 1 = tamaño
    private var desc = true                    // true = más nuevo / más grande primero
    private lateinit var grid: GridView
    private lateinit var btnFotos: Button
    private lateinit var btnVideos: Button
    private lateinit var btnFecha: Button
    private lateinit var btnTam: Button
    private lateinit var btnDelete: Button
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

    private fun thumb(f: File): Bitmap? {
        Thumbs.load(this, f)?.let { return it }
        val b = makeThumb(f) ?: return null
        Thumbs.save(this, f, b)
        return b
    }

    private fun makeThumb(f: File): Bitmap? {
        return try {
            Vault.open(f).use { ds ->
                if (f.name.endsWith(".video")) {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(ds)
                        val b = r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (b == null) null else {
                            val s = 256f / maxOf(b.width, b.height)
                            if (s < 1f) Bitmap.createScaledBitmap(
                                b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true
                            ) else b
                        }
                    } finally { r.release() }
                } else {
                    if (ds.getSize() > 80L * 1024 * 1024) null
                    else ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(Vault.readAll(ds)))) { dec, info, _ ->
                        val m = maxOf(info.size.width, info.size.height)
                        if (m > 400) {
                            val s = 400f / m
                            dec.setTargetSize((info.size.width * s).toInt().coerceAtLeast(1),
                                (info.size.height * s).toInt().coerceAtLeast(1))
                        }
                    }
                }
            }
        } catch (e: Throwable) { null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireUnlocked()) return
        Crypto.init(this)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        cell = resources.displayMetrics.widthPixels / 3

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        status = TextView(this).apply { setPadding(dp(12), dp(12), dp(12), dp(4)) }
        grid = GridView(this).apply {
            numColumns = 3; horizontalSpacing = 2; verticalSpacing = 2
            adapter = this@VaultActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                if (busy) return@setOnItemClickListener
                if (selected.isEmpty()) {
                    startActivityForResult(Intent(this@VaultActivity, ViewerActivity::class.java)
                        .putStringArrayListExtra("paths", ArrayList(files.map { it.path }))
                        .putExtra("index", pos), 101)
                } else this@VaultActivity.toggleSel(pos)
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                if (!busy) this@VaultActivity.toggleSel(pos)
                true
            }
        }
        fun btn(t: String, onClick: () -> Unit) = Button(this).apply {
            text = t; textSize = 12f; setOnClickListener { onClick() }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRestore = btn("Sacar (0)") { confirm() }
        for (b in listOf(
            btn("Todo") { files.forEach { selected.add(it.name) }; adapter.notifyDataSetChanged(); refresh() },
            btn("Ninguno") { selected.clear(); adapter.notifyDataSetChanged(); refresh() },
            btn("Volver") { if (busy) busyToast() else finish() },
            btnRestore
        )) bar.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        btnDelete = btn("Eliminar (0)") { confirmDelete() }
        val bar2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (b in listOf(
            btnDelete,
            btn("Respaldar llave") {
                startActivityForResult(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "KovichBaul_llave.bak"), 201)
            },
            btn("Ajustes") { showSettings() }
        )) bar2.addView(b, LinearLayout.LayoutParams(0, -2, 1f))

        btnFotos = btn("Fotos") { setMode(1) }
        btnVideos = btn("Videos") { setMode(2) }
        btnFecha = btn("Fecha") { setSort(0) }
        btnTam = btn("Tamaño") { setSort(1) }
        val barF = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (b in listOf(btnFotos, btnVideos, btnFecha, btnTam)) barF.addView(b, LinearLayout.LayoutParams(0, -2, 1f))

        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(barF, LinearLayout.LayoutParams(-1, -2))
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        root.addView(bar2, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
        load()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        if (requestCode == 101) { load(); return }
        val uri = data?.data ?: return
        if (requestCode == 201) KeyUi.export(this, uri)
        if (requestCode == 202) KeyUi.import(this, uri) { cache.evictAll(); adapter.notifyDataSetChanged() }
    }

    private fun toggleSel(pos: Int) {
        val n = files[pos].name
        if (!selected.remove(n)) selected.add(n)
        adapter.notifyDataSetChanged(); refresh()
    }

    /** Cifra en el lugar un archivo que haya quedado sin cifrar (versión anterior). */
    private fun encryptInPlace(dir: File, f: File): Boolean {
        val tmp = File(dir, f.name + ".tmp")
        return try {
            val lm = f.lastModified()
            val len = f.length()
            f.inputStream().use { i -> tmp.outputStream().use { o -> Crypto.encrypt(i, o) } }
            if (Crypto.verify(tmp, len)) {
                tmp.setLastModified(lm)
                if (tmp.renameTo(f)) true else { tmp.delete(); false }
            } else { tmp.delete(); false }
        } catch (e: Exception) { tmp.delete(); false }
    }

    private fun load() {
        busy = true
        workStart()
        status.text = "Abriendo baúl…"
        Thread {
            val dir = Util.ensureVault()
            dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() }
            val list = dir.listFiles { f -> f.isFile && (f.name.endsWith(".foto") || f.name.endsWith(".video")) }
                ?.sortedByDescending { it.name } ?: emptyList()
            val plain = list.filter { !Crypto.isEncrypted(it) }
            var migrated = 0
            if (plain.isNotEmpty()) {
                Crypto.ensureKey()
                for ((i, f) in plain.withIndex()) {
                    runOnUiThread { status.text = "Cifrando archivos anteriores ${i + 1}/${plain.size}…" }
                    if (encryptInPlace(dir, f)) migrated++
                }
            }
            Thumbs.cleanup(this@VaultActivity, list)
            runOnUiThread {
                workEnd()
                all.clear(); all.addAll(list)
                busy = false
                applyView()
                if (migrated > 0) Toast.makeText(this, "$migrated archivos anteriores cifrados", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun busyToast() =
        Toast.makeText(this, "Espera a que termine la operación", Toast.LENGTH_SHORT).show()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (busy) busyToast() else super.onBackPressed() }

    private fun confirmDelete() {
        if (selected.isEmpty() || busy) return
        AlertDialog.Builder(this)
            .setTitle("Eliminar")
            .setMessage("¿Eliminar ${selected.size} archivos del baúl? No se pueden recuperar.")
            .setPositiveButton("Eliminar") { _, _ -> doDelete() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun doDelete() {
        val list = files.filter { selected.contains(it.name) }
        var n = 0
        for (f in list) {
            Thumbs.delete(this, f)
            if (f.delete()) { n++; cache.remove(f.name) }
        }
        all.removeAll(list.toSet())
        selected.clear()
        applyView()
        Toast.makeText(this, "Eliminados: $n" + if (n < list.size) " (${list.size - n} no se pudieron)" else "",
            Toast.LENGTH_LONG).show()
    }

    private fun showSettings() {
        val bio = if (Pin.bioEnabled(this)) "activada" else "desactivada"
        AlertDialog.Builder(this)
            .setTitle("Ajustes")
            .setItems(arrayOf("Cambiar PIN", "Importar llave", "Huella digital: $bio")) { _, which ->
                when (which) {
                    0 -> PinUi.change(this)
                    1 -> startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 202)
                    2 -> PinUi.toggleBio(this)
                }
            }.show()
    }

    private fun setMode(m: Int) {
        mode = if (mode == m) 0 else m   // tocar el botón activo otra vez muestra todo
        selected.clear()
        applyView()
    }

    private fun setSort(by: Int) {
        if (sortBy == by) desc = !desc else { sortBy = by; desc = true }
        applyView()
    }

    private fun applyView() {
        val base = when (mode) {
            1 -> all.filter { it.name.endsWith(".foto") }
            2 -> all.filter { it.name.endsWith(".video") }
            else -> all.toList()
        }
        val key = base.associateWith { if (sortBy == 0) it.lastModified() else it.length() }
        val cmp = compareBy<File>({ key[it] }, { it.name })
        files.clear()
        files.addAll(if (desc) base.sortedWith(cmp.reversed()) else base.sortedWith(cmp))
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
        refresh()
    }

    private fun refresh() {
        val nf = all.count { it.name.endsWith(".foto") }
        val nv = all.size - nf
        val arrow = if (desc) "▼" else "▲"
        btnFotos.text = (if (mode == 1) "● " else "") + "Fotos ($nf)"
        btnVideos.text = (if (mode == 2) "● " else "") + "Videos ($nv)"
        btnFecha.text = "Fecha" + if (sortBy == 0) " $arrow" else ""
        btnTam.text = "Tamaño" + if (sortBy == 1) " $arrow" else ""
        btnRestore.text = "Sacar (${selected.size})"
        btnDelete.text = "Eliminar (${selected.size})"
        status.text = "Mostrando ${files.size} de ${all.size} · ${selected.size} seleccionados\nToca para ver · mantén para seleccionar"
    }

    private fun confirm() {
        if (selected.isEmpty() || busy) return
        AlertDialog.Builder(this)
            .setMessage("¿Sacar ${selected.size} archivos del baúl? Se descifran y vuelven a la galería (Pictures/Restaurado o Movies/Restaurado).")
            .setPositiveButton("Sacar") { _, _ -> restore() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun restore() {
        val list = files.filter { selected.contains(it.name) }
        busy = true
        workStart()
        Thread {
            var ok = 0; var fail = 0
            for ((i, f) in list.withIndex()) {
                var created: Uri? = null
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
                    val u = contentResolver.insert(coll, v)!!
                    created = u
                    contentResolver.openOutputStream(u)!!.use { out -> Crypto.decryptTo(f, out) }
                    val v2 = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                    contentResolver.update(u, v2, null, null)
                    f.delete()
                    ok++
                } catch (e: Exception) {
                    created?.let { try { contentResolver.delete(it, null, null) } catch (x: Exception) { } }
                    fail++
                }
                runOnUiThread { status.text = "Sacando ${i + 1}/${list.size}…" }
            }
            runOnUiThread {
                workEnd()
                selected.clear(); cache.evictAll(); load()
                Toast.makeText(this, "Listo: $ok restaurados" + if (fail > 0) ", $fail fallaron" else "", Toast.LENGTH_LONG).show()
            }
        }.start()
    }
}
