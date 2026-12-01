package ir.amirab.util

import okio.FileSystem
import okio.IOException
import okio.Path.Companion.toOkioPath
import java.io.File


fun File.toUpUntil(
    condition: (File) -> Boolean
): File? {
    var file: File? = this
    while (true) {
        if (file == null) {
            return null
        }
        if (condition(file)) {
            return file
        }
        file = file.parentFile
    }
}

fun File.tryAtomicMove(destination: File) {
    val srcCanonical = runCatching { canonicalFile }.getOrElse { absoluteFile }
    val dstCanonical = runCatching { destination.canonicalFile }.getOrElse { destination.absoluteFile }
    if (srcCanonical == dstCanonical) {
        return
    }
    destination.parentFile?.mkdirs()
    val target = destination.toOkioPath()
    val source = toOkioPath()
    try {
        FileSystem.SYSTEM.atomicMove(source, target)
    } catch (_: IOException) {
        // 跨卷移动或不支持 atomicMove 时先复制到目标同目录临时文件并校验长度，再替换并删除源文件
        val tempTarget = File(
            destination.parentFile,
            ".${destination.name}.kmdm_move_${System.nanoTime()}.tmp",
        )
        val tempOkio = tempTarget.toOkioPath()
        try {
            FileSystem.SYSTEM.copy(source, tempOkio)
            val expectedLength = length()
            if (tempTarget.length() != expectedLength) {
                throw IOException("Copied file size mismatch: expected=$expectedLength actual=${tempTarget.length()}")
            }
            try {
                FileSystem.SYSTEM.atomicMove(tempOkio, target)
            } catch (_: IOException) {
                FileSystem.SYSTEM.delete(target, mustExist = false)
                if (!tempTarget.renameTo(destination)) {
                    FileSystem.SYSTEM.copy(tempOkio, target)
                    FileSystem.SYSTEM.delete(tempOkio, mustExist = false)
                }
            }
            FileSystem.SYSTEM.delete(source, mustExist = false)
        } catch (copyError: Throwable) {
            runCatching { tempTarget.delete() }
            throw copyError
        }
    }
}
