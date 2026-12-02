package ir.amirab.util.desktop.poweraction

import ir.amirab.util.execAndWait

class PowerActionMac : PowerAction {
    override fun initiate(config: PowerActionConfig): Boolean {
        return when (config.type) {
            PowerActionConfig.Type.Shutdown -> shutdown(config.force)
            PowerActionConfig.Type.Hibernate -> sleep()
            PowerActionConfig.Type.Sleep -> sleep()
        }
    }

    private fun sleep(): Boolean {
        return execAndWait(arrayOf("pmset", "sleepnow"))
    }

    private fun shutdown(force: Boolean): Boolean {
        return execAndWait(
            arrayOf(
                "osascript", "-e", "tell application \"System Events\" to shut down"
            )
        )
    }
}
