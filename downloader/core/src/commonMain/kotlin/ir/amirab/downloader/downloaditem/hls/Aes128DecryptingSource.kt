package ir.amirab.downloader.downloaditem.hls

import okio.BufferedSource
import okio.Source

/**
 * 流式解密 HLS AES-128-CBC 加密分片
 */
expect fun wrapAes128CbcSource(
    source: BufferedSource,
    key: ByteArray,
    iv: ByteArray,
): Source

/**
 * 按 RFC 8216 计算 16 字节 AES-128 CBC IV：
 * - 若清单显式给出 0x... 十六进制 IV，按大端右对齐填充至 16 字节；
 * - 否则以媒体分片序号（mediaSequence + index）构成 16 字节大端整数。
 */
fun computeHlsIv(ivHex: String?, mediaSequenceIndex: Long): ByteArray {
    val iv = ByteArray(16)
    val cleaned = ivHex?.trim()
    if (!cleaned.isNullOrEmpty()) {
        val hex = cleaned.removePrefix("0x").removePrefix("0X")
        if (hex.isNotEmpty() && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            val padded = if (hex.length % 2 == 1) "0$hex" else hex
            val rawBytes = ByteArray(padded.length / 2) { idx ->
                padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
            }
            val copyLen = minOf(rawBytes.size, 16)
            rawBytes.copyInto(
                destination = iv,
                destinationOffset = 16 - copyLen,
                startIndex = rawBytes.size - copyLen,
                endIndex = rawBytes.size,
            )
            return iv
        }
    }
    // RFC 8216 默认 IV：128-bit big-endian mediaSequenceIndex
    var seq = mediaSequenceIndex
    for (i in 15 downTo 8) {
        iv[i] = (seq and 0xFFL).toByte()
        seq = seq ushr 8
    }
    return iv
}
