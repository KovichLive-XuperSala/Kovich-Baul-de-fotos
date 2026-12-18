package com.kovich.baul

import android.content.Context
import android.media.MediaDataSource
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class NoKeyException(id: String) : Exception("Falta la llave $id")

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
fun String.hexToBytes(): ByteArray = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

/**
 * Formato de archivo cifrado (.foto / .video):
 *   "KBV1" (4) + id de llave (4) + sal (16) + N bloques AES-GCM de 1 MiB (+16 de etiqueta cada uno).
 * La llave de cada archivo = HMAC-SHA256(llave maestra, sal). La llave maestra vive envuelta
 * con una llave del Android Keystore (no sale del chip de seguridad del cel).
 */
object Crypto {
    const val CHUNK = 1 shl 20
    const val TAG = 16
    const val HEADER = 24
    val MAGIC = byteArrayOf(0x4B, 0x42, 0x56, 0x31)

    private const val ALIAS = "kovich_baul_wrap"
    private val rnd = SecureRandom()
    private lateinit var ctx: Context
    private val keys = LinkedHashMap<String, ByteArray>()
    private var current: String? = null

    private fun prefs() = ctx.getSharedPreferences("baul_keys", Context.MODE_PRIVATE)

    @Synchronized
    fun init(c: Context) {
        if (::ctx.isInitialized) return
        ctx = c.applicationContext
        val set = prefs().getStringSet("ring", emptySet()) ?: emptySet()
        for (e in set) {
            try {
                val i = e.indexOf('|')
                keys[e.substring(0, i)] = unwrap(Base64.decode(e.substring(i + 1), Base64.NO_WRAP))
            } catch (x: Exception) { }
        }
        val cur = prefs().getString("cur", null)
        current = if (cur != null && keys.containsKey(cur)) cur else keys.keys.firstOrNull()
    }

    fun hasKeys() = keys.isNotEmpty()
    fun backedUp() = prefs().getBoolean("backedUp", false)
    fun markBackedUp() { prefs().edit().putBoolean("backedUp", true).commit() }

    @Synchronized
    fun ensureKey() {
        if (current == null) {
            val m = ByteArray(32)
            rnd.nextBytes(m)
            addKey(m, true)
        }
    }

    @Synchronized
    fun addKey(m: ByteArray, makeCurrent: Boolean): Boolean {
        val id = keyId(m)
        var added = false
        if (!keys.containsKey(id)) {
            val set = HashSet(prefs().getStringSet("ring", emptySet()) ?: emptySet())
            set.add(id + "|" + Base64.encodeToString(wrap(m), Base64.NO_WRAP))
            prefs().edit().putStringSet("ring", set).commit()
            keys[id] = m
            added = true
        }
        if (makeCurrent || current == null) {
            current = id
            prefs().edit().putString("cur", id).commit()
        }
        return added
    }

    private fun keyId(m: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(m).copyOf(4).toHex()

    // ---- llave envuelta por el Keystore ----
    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return g.generateKey()
    }

    private fun wrap(raw: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey())
        return c.iv + c.doFinal(raw)
    }

    private fun unwrap(b: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, b.copyOfRange(0, 12)))
        return c.doFinal(b, 12, b.size - 12)
    }

    // ---- llaves por archivo ----
    fun keyFor(id: String): ByteArray = keys[id] ?: throw NoKeyException(id)

    fun fileKey(master: ByteArray, salt: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(master, "HmacSHA256"))
        return SecretKeySpec(mac.doFinal(salt), "AES")
    }

    fun nonce(idx: Long): ByteArray {
        val n = ByteArray(12)
        for (i in 0 until 8) n[11 - i] = (idx shr (8 * i)).toByte()
        return n
    }

    private fun readFully(inp: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = inp.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    fun encrypt(inp: InputStream, out: OutputStream) {
        val id = current ?: throw IllegalStateException("Sin llave")
        val master = keys[id]!!
        val salt = ByteArray(16)
        rnd.nextBytes(salt)
        out.write(MAGIC); out.write(id.hexToBytes()); out.write(salt)
        val fk = fileKey(master, salt)
        var cur = ByteArray(CHUNK)
        var nxt = ByteArray(CHUNK)
        var curN = readFully(inp, cur)
        var idx = 0L
        while (true) {
            val nxtN = if (curN == CHUNK) readFully(inp, nxt) else 0
            val last = nxtN == 0
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, fk, GCMParameterSpec(128, nonce(idx)))
            c.updateAAD(byteArrayOf(if (last) 1 else 0))
            out.write(c.doFinal(cur, 0, curN))
            if (last) break
            val t = cur; cur = nxt; nxt = t
            curN = nxtN
            idx++
        }
        out.flush()
    }

    fun isEncrypted(f: File): Boolean = try {
        if (f.length() < HEADER + TAG) false
        else RandomAccessFile(f, "r").use { r ->
            val b = ByteArray(4)
            r.readFully(b)
            b.contentEquals(MAGIC)
        }
    } catch (e: Exception) { false }

    /** Descifra todo el archivo y comprueba que se pueda leer completo (y el tamaño, si se conoce). */
    fun verify(f: File, expectedPlainSize: Long): Boolean = try {
        Vault.open(f).use { ds ->
            val buf = ByteArray(CHUNK)
            var pos = 0L
            val size = ds.getSize()
            while (pos < size) {
                val r = ds.readAt(pos, buf, 0, CHUNK)
                if (r <= 0) return false
                pos += r
            }
            expectedPlainSize <= 0 || size == expectedPlainSize
        }
    } catch (e: Exception) { false }

    /** Descifra a un flujo de salida; devuelve los bytes escritos. */
    fun decryptTo(f: File, out: OutputStream): Long {
        Vault.open(f).use { ds ->
            val buf = ByteArray(CHUNK)
            var pos = 0L
            val size = ds.getSize()
            while (pos < size) {
                val r = ds.readAt(pos, buf, 0, CHUNK)
                if (r <= 0) throw IOException("lectura incompleta")
                out.write(buf, 0, r)
                pos += r
            }
            out.flush()
            return pos
        }
    }

    // ---- respaldo de llaves (protegido con contraseña) ----
    private fun pbkdf(pass: CharArray, salt: ByteArray): SecretKeySpec {
        val f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(f.generateSecret(PBEKeySpec(pass, salt, 200_000, 256)).encoded, "AES")
    }

    @Synchronized
    fun exportKeys(pass: CharArray): ByteArray {
        val sb = StringBuilder()
        for ((id, k) in keys) sb.append(id).append(':').append(k.toHex()).append('\n')
        val salt = ByteArray(16); rnd.nextBytes(salt)
        val iv = ByteArray(12); rnd.nextBytes(iv)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, pbkdf(pass, salt), GCMParameterSpec(128, iv))
        return "KBK1".toByteArray() + salt + iv + c.doFinal(sb.toString().toByteArray())
    }

    fun importKeys(data: ByteArray, pass: CharArray): Int {
        require(data.size > 4 + 16 + 12 + 16 && String(data, 0, 4) == "KBK1") { "archivo inválido" }
        val salt = data.copyOfRange(4, 20)
        val iv = data.copyOfRange(20, 32)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, pbkdf(pass, salt), GCMParameterSpec(128, iv))
        val text = String(c.doFinal(data, 32, data.size - 32))
        var n = 0
        for (line in text.lines()) {
            if (line.isBlank()) continue
            val id = line.substringBefore(':')
            val m = line.substringAfter(':').hexToBytes()
            if (keyId(m) == id) { addKey(m, false); n++ }
        }
        return n
    }
}

/** Acceso aleatorio a un archivo cifrado (sirve para ver fotos y reproducir videos con avance/retroceso). */
class EncFile(file: File) : MediaDataSource() {
    private val raf = RandomAccessFile(file, "r")
    private val fk: SecretKeySpec
    private val nChunks: Long
    private val plainSize: Long
    private val total: Long
    private var cacheIdx = -1L
    private var cacheBuf: ByteArray? = null
    private val enc = ByteArray(Crypto.CHUNK + Crypto.TAG)

    init {
        val head = ByteArray(Crypto.HEADER)
        raf.readFully(head)
        require(head.copyOfRange(0, 4).contentEquals(Crypto.MAGIC)) { "no es un archivo cifrado" }
        val id = head.copyOfRange(4, 8).toHex()
        fk = Crypto.fileKey(Crypto.keyFor(id), head.copyOfRange(8, 24))
        total = raf.length()
        val l = total - Crypto.HEADER
        val step = (Crypto.CHUNK + Crypto.TAG).toLong()
        nChunks = maxOf(1L, (l + step - 1) / step)
        val lastCipher = l - (nChunks - 1) * step
        plainSize = (nChunks - 1) * Crypto.CHUNK + lastCipher - Crypto.TAG
        require(plainSize >= 0) { "archivo truncado" }
    }

    override fun getSize(): Long = plainSize

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= plainSize) return -1
        var pos = position
        var off = offset
        var left = minOf(size.toLong(), plainSize - position).toInt()
        var done = 0
        while (left > 0) {
            val idx = pos / Crypto.CHUNK
            val chunk = chunk(idx)
            val inChunk = (pos - idx * Crypto.CHUNK).toInt()
            val n = minOf(left, chunk.size - inChunk)
            System.arraycopy(chunk, inChunk, buffer, off, n)
            pos += n; off += n; left -= n; done += n
        }
        return done
    }

    private fun chunk(idx: Long): ByteArray {
        if (idx == cacheIdx) return cacheBuf!!
        val step = (Crypto.CHUNK + Crypto.TAG).toLong()
        val last = idx == nChunks - 1
        val start = Crypto.HEADER + idx * step
        val len = if (last) (total - start).toInt() else step.toInt()
        raf.seek(start)
        raf.readFully(enc, 0, len)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, fk, GCMParameterSpec(128, Crypto.nonce(idx)))
        c.updateAAD(byteArrayOf(if (last) 1 else 0))
        val plain = c.doFinal(enc, 0, len)
        cacheIdx = idx
        cacheBuf = plain
        return plain
    }

    override fun close() { raf.close() }
}

/** Archivo sin cifrar (por si queda alguno de la versión anterior). */
class PlainFile(f: File) : MediaDataSource() {
    private val raf = RandomAccessFile(f, "r")
    override fun getSize(): Long = raf.length()

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= raf.length()) return -1
        raf.seek(position)
        return raf.read(buffer, offset, size)
    }

    override fun close() { raf.close() }
}

object Vault {
    fun open(f: File): MediaDataSource = if (Crypto.isEncrypted(f)) EncFile(f) else PlainFile(f)

    fun readAll(ds: MediaDataSource, max: Long = 120L * 1024 * 1024): ByteArray {
        val n = ds.getSize()
        if (n > max) throw IOException("archivo demasiado grande")
        val out = ByteArray(n.toInt())
        var pos = 0
        while (pos < out.size) {
            val r = ds.readAt(pos.toLong(), out, pos, minOf(Crypto.CHUNK, out.size - pos))
            if (r <= 0) throw IOException("lectura incompleta")
            pos += r
        }
        return out
    }
}
