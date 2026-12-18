package com.kovich.baul

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** Miniaturas cifradas, guardadas en la memoria privada de la app (nadie más las ve). */
object Thumbs {
    private fun dir(ctx: Context): File = File(ctx.filesDir, "thumbs").also { it.mkdirs() }
    private fun name(f: File) = "${f.name}_${f.length()}_${f.lastModified()}.t"

    fun load(ctx: Context, f: File): Bitmap? {
        val tf = File(dir(ctx), name(f))
        if (!tf.exists()) return null
        return try {
            val bytes = Vault.open(tf).use { Vault.readAll(it, 4L * 1024 * 1024) }
            val b = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (b == null) tf.delete()
            b
        } catch (e: Exception) { null }
    }

    fun save(ctx: Context, f: File, bmp: Bitmap) {
        try {
            val bos = ByteArrayOutputStream()
            if (!bmp.compress(Bitmap.CompressFormat.JPEG, 80, bos)) return
            val d = dir(ctx)
            val tmp = File(d, "${name(f)}.${System.nanoTime()}.tmp")
            tmp.outputStream().use { Crypto.encrypt(ByteArrayInputStream(bos.toByteArray()), it) }
            if (!tmp.renameTo(File(d, name(f)))) tmp.delete()
        } catch (e: Exception) { }
    }

    fun delete(ctx: Context, f: File) { File(dir(ctx), name(f)).delete() }

    /** Borra las miniaturas de archivos que ya no existen o cambiaron. */
    fun cleanup(ctx: Context, valid: List<File>) {
        val keep = valid.map { name(it) }.toHashSet()
        dir(ctx).listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }
}
