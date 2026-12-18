package com.kovich.baul

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.LruCache
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class GalleryActivity : Activity() {

    class Item(
        val id: Long, val uri: Uri, val name: String, val video: Boolean,
        val date: Long, val size: Long, val bucket: String
    )

    private val all = ArrayList<Item>()
    private val shown = ArrayList<Item>()
    private val selected = LinkedHashSet<Long>()
    private val bucketKeys = ArrayList<String?>()
    private val cache = LruCache<Long, Bitmap>(150)
    private val pool = Executors.newFixedThreadPool(3)
    private val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)

    private lateinit var grid: GridView
    private lateinit var status: TextView
    private lateinit var spinner: Spinner
    private lateinit var btnMove: Button

    private var cell = 300
    private var askedMedia = false
    private var askedAll = false
    private var loaded = false
    private var busy = false

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(p: Int) = shown[p]
        override fun getItemId(p: Int) = shown[p].id

        override fun getView(p: Int, convertView: View?, parent: ViewGroup?): View {
            val fl = (convertView as? FrameLayout) ?: FrameLayout(this@GalleryActivity).apply {
                layoutParams = AbsListViewLP(cell)
                setBackgroundColor(Color.LTGRAY)
                addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP },
                    FrameLayout.LayoutParams(-1, -1))
                addView(TextView(context).apply {
                    text = "✓"; textSize = 22f; setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER; setBackgroundColor(0x884488FF.toInt())
                    visibility = View.GONE
                }, FrameLayout.LayoutParams(-1, -1))
                addView(TextView(context).apply {
                    text = "▶"; textSize = 14f; setTextColor(Color.WHITE)
                    setBackgroundColor(0x88000000.toInt()); visibility = View.GONE
                }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
            }
            val it = shown[p]
            val iv = fl.getChildAt(0) as ImageView
            val chk = fl.getChildAt(1)
            val vid = fl.getChildAt(2)
            chk.visibility = if (selected.contains(it.id)) View.VISIBLE else View.GONE
            vid.visibility = if (it.video) View.VISIBLE else View.GONE
            iv.tag = it.id
            val c = cache.get(it.id)
            if (c != null) {
                iv.setImageBitmap(c)
            } else {
                iv.setImageBitmap(null)
                pool.execute {
                    try {
                        val b = contentResolver.loadThumbnail(it.uri, Size(256, 256), null)
                        cache.put(it.id, b)
                        runOnUiThread { if (iv.tag == it.id) iv.setImageBitmap(b) }
                    } catch (e: Exception) { }
                }
            }
            return fl
        }
    }

    private fun AbsListViewLP(h: Int) = android.widget.AbsListView.LayoutParams(-1, h)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!requireUnlocked()) return
        Crypto.init(this)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        cell = resources.displayMetrics.widthPixels / 3

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        spinner = Spinner(this)
        status = TextView(this).apply { setPadding(dp(12), dp(4), dp(12), dp(4)); text = "…" }
        grid = GridView(this).apply {
            numColumns = 3
            horizontalSpacing = 2
            verticalSpacing = 2
            adapter = this@GalleryActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                val id = shown[pos].id
                if (!selected.remove(id)) selected.add(id)
                this@GalleryActivity.adapter.notifyDataSetChanged()
                refreshButtons()
            }
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnAll = Button(this).apply {
            text = "Todo"; setOnClickListener {
                shown.forEach { selected.add(it.id) }
                adapter.notifyDataSetChanged(); refreshButtons()
            }
        }
        val btnNone = Button(this).apply {
            text = "Ninguno"; setOnClickListener {
                selected.clear(); adapter.notifyDataSetChanged(); refreshButtons()
            }
        }
        val btnVault = Button(this).apply {
            text = "Baúl"; setOnClickListener {
                if (Environment.isExternalStorageManager()) startActivity(Intent(this@GalleryActivity, VaultActivity::class.java))
            }
        }
        btnMove = Button(this).apply { text = "Mover (0)"; setOnClickListener { confirmMove() } }
        for (b in listOf(btnAll, btnNone, btnVault, btnMove)) {
            b.textSize = 12f
            bar.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        root.addView(spinner, LinearLayout.LayoutParams(-1, -2))
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (!Session.unlocked) return
        proceed()
    }

    private fun mediaGranted(): Boolean {
        val perms = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        return perms.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    private fun proceed() {
        if (!mediaGranted()) {
            if (!askedMedia) {
                askedMedia = true
                val perms = if (Build.VERSION.SDK_INT >= 33)
                    arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
                else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                requestPermissions(perms, 1)
            } else status.text = "Falta el permiso de fotos y videos. Actívalo en Ajustes > Apps > Baúl."
            return
        }
        if (!Environment.isExternalStorageManager()) {
            if (!askedAll) {
                askedAll = true
                AlertDialog.Builder(this)
                    .setMessage("Para crear la carpeta Kovich/Camera necesito el permiso \"Acceso a todos los archivos\". Actívalo para Baúl y regresa.")
                    .setPositiveButton("Ir a Ajustes") { _, _ ->
                        startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")))
                    }.setCancelable(false).show()
            } else status.text = "Falta el permiso \"Acceso a todos los archivos\"."
            return
        }
        if (!loaded && !busy) { loaded = true; load() }
    }

    private fun load() {
        status.text = "Cargando…"
        Thread {
            val list = ArrayList<Item>()
            val proj = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.MEDIA_TYPE,
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME
            )
            val sel = "${MediaStore.Files.FileColumns.MEDIA_TYPE}=? OR ${MediaStore.Files.FileColumns.MEDIA_TYPE}=?"
            contentResolver.query(
                MediaStore.Files.getContentUri("external"), proj, sel, arrayOf("1", "3"),
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: "x.bin"
                    val video = c.getInt(2) == 3
                    var d = c.getLong(3)
                    if (d <= 0) d = c.getLong(4) * 1000
                    val base = if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    list.add(Item(id, ContentUris.withAppendedId(base, id), name, video, d,
                        c.getLong(5), c.getString(6) ?: "(sin carpeta)"))
                }
            }
            runOnUiThread {
                all.clear(); all.addAll(list)
                val groups = list.groupBy { it.bucket }.toList().sortedByDescending { it.second.size }
                bucketKeys.clear(); bucketKeys.add(null)
                val labels = ArrayList<String>()
                labels.add("Todas las carpetas (${list.size})")
                for ((k, v) in groups) { bucketKeys.add(k); labels.add("$k (${v.size})") }
                spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
                spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = applyFilter(pos)
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
                applyFilter(0)
            }
        }.start()
    }

    private fun applyFilter(pos: Int) {
        val key = bucketKeys.getOrNull(pos)
        shown.clear()
        shown.addAll(if (key == null) all else all.filter { it.bucket == key })
        adapter.notifyDataSetChanged()
        refreshButtons()
    }

    private fun refreshButtons() {
        btnMove.text = "Mover (${selected.size})"
        status.text = "${shown.size} archivos · ${selected.size} seleccionados"
    }

    private fun confirmMove() {
        if (selected.isEmpty() || busy) return
        AlertDialog.Builder(this)
            .setMessage("¿Mover ${selected.size} archivos al baúl? Se borrarán de la galería.")
            .setPositiveButton("Mover") { _, _ -> move() }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun move() {
        val items = all.filter { selected.contains(it.id) }
        if (items.isEmpty()) return
        busy = true
        btnMove.isEnabled = false
        workStart()
        Thread {
            Crypto.ensureKey()
            val dir = Util.ensureVault()
            val counters = HashMap<String, Int>()
            val done = ArrayList<Item>()
            var fail = 0
            for ((i, it) in items.withIndex()) {
                try {
                    val ds = fmt.format(Date(it.date))
                    val ext = it.name.substringAfterLast('.', "bin").lowercase(Locale.ROOT)
                    val suffix = if (it.video) "video" else "foto"
                    val n = (counters[ds] ?: Util.maxSerial(dir, ds)) + 1
                    counters[ds] = n
                    val dest = File(dir, "${ds}_${"%05d".format(n)}_${ext}.$suffix")
                    val tmp = File(dir, dest.name + ".tmp")
                    try {
                        contentResolver.openInputStream(it.uri)!!.use { inp ->
                            tmp.outputStream().use { out -> Crypto.encrypt(inp, out) }
                        }
                        if (!Crypto.verify(tmp, it.size)) throw IOException("verificación falló")
                        tmp.setLastModified(it.date)
                        if (!tmp.renameTo(dest)) throw IOException("no se pudo renombrar")
                    } catch (e: Exception) {
                        tmp.delete()
                        throw e
                    }
                    try {
                        Thumbs.save(this@GalleryActivity, dest,
                            contentResolver.loadThumbnail(it.uri, Size(256, 256), null))
                    } catch (e: Exception) { }
                    done.add(it)
                } catch (e: Exception) { fail++ }
                runOnUiThread { status.text = "Moviendo ${i + 1}/${items.size}…" }
            }
            // Solo se borra el original si la copia salió completa
            val pending = ArrayList<Uri>()
            for (d in done) {
                try {
                    if (contentResolver.delete(d.uri, null, null) == 0) pending.add(d.uri)
                } catch (e: Exception) { pending.add(d.uri) }
            }
            runOnUiThread { afterMove(done.size, fail, pending) }
        }.start()
    }

    private fun afterMove(ok: Int, fail: Int, pending: List<Uri>) {
        busy = false
        workEnd()
        btnMove.isEnabled = true
        selected.clear()
        status.text = "Listo: $ok en el baúl" + if (fail > 0) ", $fail fallaron (siguen en la galería)" else ""
        if (ok > 0 && !Crypto.backedUp()) {
            AlertDialog.Builder(this)
                .setTitle("Respalda tu llave")
                .setMessage("Tus archivos quedaron cifrados. Entra a Baúl > Respaldar llave y guarda el respaldo fuera del cel. Sin ese respaldo, si se desinstala la app, se borran sus datos o cambias de cel, los archivos no se podrán abrir nunca.")
                .setPositiveButton("Entendido", null)
                .show()
        }
        if (pending.isNotEmpty()) {
            try {
                val pi = MediaStore.createDeleteRequest(contentResolver, pending)
                startIntentSenderForResult(pi.intentSender, 100, null, 0, 0, 0)
                return
            } catch (e: Exception) {
                status.text = status.text.toString() + " · No pude borrar los originales."
            }
        }
        reload()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 100) reload()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (busy) android.widget.Toast.makeText(this, "Espera a que termine de mover", android.widget.Toast.LENGTH_SHORT).show()
        else super.onBackPressed()
    }

    private fun reload() { cache.evictAll(); loaded = true; load() }
}
