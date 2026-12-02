package com.abdownloadmanager.desktop.util

import java.io.File

/**
 * 可选 FFmpeg 检测与分离音视频混流辅助工具：
 * 若用户系统 PATH 中存在 ffmpeg，支持直接无损 remux（-c copy）合并分离的 DASH 音视频轨。
 */
object FfmpegMuxer {
    fun findExecutable(): String? {
        val candidates = listOf("ffmpeg", "ffmpeg.exe")
        for (cmd in candidates) {
            val ok = runCatching {
                val p = ProcessBuilder(cmd, "-version")
                    .redirectErrorStream(true)
                    .start()
                p.waitFor() == 0
            }.getOrDefault(false)
            if (ok) return cmd
        }
        return null
    }

    fun isAvailable(): Boolean = findExecutable() != null

    fun muxAudioVideo(
        videoFile: File,
        audioFile: File,
        outputFile: File,
    ): Boolean {
        val exe = findExecutable() ?: return false
        return runCatching {
            val p = ProcessBuilder(
                exe,
                "-y",
                "-i", videoFile.absolutePath,
                "-i", audioFile.absolutePath,
                "-c", "copy",
                outputFile.absolutePath,
            )
                .redirectErrorStream(true)
                .start()
            p.waitFor() == 0 && outputFile.exists() && outputFile.length() > 0L
        }.getOrDefault(false)
    }
}
