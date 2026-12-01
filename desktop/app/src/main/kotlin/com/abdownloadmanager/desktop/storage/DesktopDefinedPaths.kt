package com.abdownloadmanager.desktop.storage

import com.abdownloadmanager.shared.util.DefinedPaths
import okio.Path
import java.io.File

class DesktopDefinedPaths(
    dataDir: Path
) : DefinedPaths(
    dataDir
) {
    val pageStatesStorageFile: Path = configDir.resolve("pageStatesStorage.json")
    val renderApiFile: Path = optionsDir.resolve("renderApi.txt")
    val customThemesFile: Path = optionsDir.resolve("customThemes.json")
    val appearanceCustomizationFile: Path = optionsDir.resolve("appearanceCustomization.json")
    val extensionSyncConfigFile: Path = optionsDir.resolve("extensionSyncConfig.json")
    val customBackgroundsDir: Path = configDir.resolve("custom_backgrounds")
    val customIconsDir: Path = configDir.resolve("custom_icons")

    // optional read only properties file
    val appPropertiesFile = configDir.resolve("app.properties")

    // cached binaries or dlls should be saved here
    val nativeCacheDir: Path = systemDir.resolve("native-cache")
}
