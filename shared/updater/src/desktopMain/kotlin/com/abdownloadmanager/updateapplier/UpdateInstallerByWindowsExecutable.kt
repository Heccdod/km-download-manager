package com.abdownloadmanager.updateapplier

import java.io.File

class UpdateInstallerByWindowsExecutable(
    private val executable: File,
    private val installationFolder: String? = null,
) : UpdateInstaller {
    override fun installUpdate() {
        val file = executable.absolutePath
        val command = buildList {
            add(file)
            add("/S")
            if (!installationFolder.isNullOrBlank()) {
                // NSIS 规定 /D= 必须是最后一个参数且不额外包裹引号
                add("/D=$installationFolder")
            }
        }
        ProcessBuilder(command)
            .start()
    }
}