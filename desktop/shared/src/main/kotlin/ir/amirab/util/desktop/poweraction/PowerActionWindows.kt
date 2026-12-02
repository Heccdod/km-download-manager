package ir.amirab.util.desktop.poweraction

import ir.amirab.util.execAndWait

class PowerActionWindows : PowerAction {
    override fun initiate(config: PowerActionConfig): Boolean {
        return when (config.type) {
            PowerActionConfig.Type.Shutdown -> shutdown(config.force)
            PowerActionConfig.Type.Hibernate -> hibernate()
            PowerActionConfig.Type.Sleep -> sleep()
        }
    }

    private fun shutdown(force: Boolean): Boolean {
        val command = if (force) {
            arrayOf("shutdown", "/s", "/f", "/t", "0")
        } else {
            arrayOf("shutdown", "/s", "/t", "0")
        }
        return execAndWait(command)
    }

    private fun hibernate(): Boolean {
        // Windows 下 shutdown /h 不支持 /f 参数
        return execAndWait(arrayOf("shutdown", "/h"))
    }

    private fun sleep(): Boolean {
        return execAndWait(
            arrayOf(
                "powershell",
                "-NoProfile",
                "-Command",
                "Add-Type -AssemblyName System.Windows.Forms; [System.Windows.Forms.Application]::SetSuspendState('Suspend', \$false, \$false)"
            )
        )
    }
}
