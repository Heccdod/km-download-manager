package ir.amirab.downloader.downloaditem.hls

import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

actual fun wrapAes128CbcSource(
    source: BufferedSource,
    key: ByteArray,
    iv: ByteArray,
): Source = AndroidAes128DecryptingSource(source, key, iv)

private class AndroidAes128DecryptingSource(
    private val delegate: BufferedSource,
    key: ByteArray,
    iv: ByteArray,
) : Source {
    private val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
        init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
    }
    private val pendingPlaintext = Buffer()
    private val readBuffer = ByteArray(64 * 1024)
    private var finalized = false

    override fun read(sink: Buffer, byteCount: Long): Long {
        if (byteCount <= 0L) return 0L
        while (pendingPlaintext.size == 0L && !finalized) {
            val readLen = delegate.read(readBuffer, 0, readBuffer.size)
            if (readLen == -1) {
                val tail = cipher.doFinal()
                if (tail.isNotEmpty()) {
                    pendingPlaintext.write(tail)
                }
                finalized = true
            } else if (readLen > 0) {
                val plain = cipher.update(readBuffer, 0, readLen)
                if (plain != null && plain.isNotEmpty()) {
                    pendingPlaintext.write(plain)
                }
            }
        }
        if (pendingPlaintext.size == 0L) return -1L
        return pendingPlaintext.read(sink, minOf(byteCount, pendingPlaintext.size))
    }

    override fun timeout(): Timeout = delegate.timeout()

    override fun close() {
        delegate.close()
    }
}
