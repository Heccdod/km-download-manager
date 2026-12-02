import buildlogic.CiUtils
import buildlogic.versioning.getAppVersionString
import io.github.z4kn4fein.semver.toVersion
import io.github.z4kn4fein.semver.toVersionOrNull
import ir.amirab.git_version.core.semanticVersionRegex
import org.jetbrains.changelog.Changelog

plugins {
    ir.amirab.`git-version-plugin`
    /**
     * retrieve latest versions of dependencies
     */
    com.github.`ben-manes`.versions
    id(Plugins.changeLog)
}

fun resolveNextDevSemVersion(fallback: String = "1.0.0"): String {
    return runCatching {
        val process = ProcessBuilder("git", "tag", "--list", "v*", "--sort=-v:refname")
            .directory(rootProject.projectDir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor() != 0) return fallback
        val latestTag = output.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            ?.removePrefix("v")
            ?: return fallback
        val parsed = latestTag.toVersionOrNull() ?: return fallback
        "${parsed.major}.${parsed.minor + 1}.0"
    }.getOrDefault(fallback)
}

val overrideAppVersion = providers.gradleProperty("appVersion").orNull?.trim()?.takeIf { it.isNotEmpty() }
val defaultSemVersion = resolveNextDevSemVersion("1.0.0")
val fallBackVersion = "$defaultSemVersion-untagged"

gitVersion {
    on {
        branch(".+") {
            "$defaultSemVersion-${it.refInfo.shortenName}-snapshot"
        }
        tag("v?${semanticVersionRegex}") {
            it.matchResult.groups.get("version")!!.value
        }
        commit {
            "$defaultSemVersion-sha.${it.refInfo.commitHash.take(5)}"
        }
    }
}
version = (overrideAppVersion ?: gitVersion.getVersion() ?: fallBackVersion).toVersion()
logger.lifecycle("version: $version")

tasks.dependencyUpdates {
    revision = "release"
    outputFormatter = "html"
    rejectVersionIf {
        val candidateVersion = candidate.version.toVersionOrNull() ?: return@rejectVersionIf true
        !candidateVersion.isStable
    }
}

// ======= begin of GitHub action stuff

val ciDir = CiUtils.getCiDir(project)
changelog {
    path.set(rootProject.layout.projectDirectory.dir("CHANGELOG.md").asFile.path)
    version.set(getAppVersionString())
}
val createChangeNoteForCi = tasks.register("createChangeNoteForCi") {
    inputs.property("appVersion", getAppVersionString())
    inputs.file(changelog.path)
    outputs.file(ciDir.changeNotesFile)
    doLast {
        val output = ciDir.changeNotesFile.get().asFile
        val bodyText = with(changelog) {
            getOrNull(getAppVersionString())?.let { item ->
                renderItem(item, Changelog.OutputType.MARKDOWN)
            }
        }.orEmpty()
        logger.lifecycle("changeNotes written in $output")
        output.writeText(bodyText)
    }
}

val createReleaseFolderForCi = tasks.register("createReleaseFolderForCi") {
    val createBinariesForCi = CiUtils.getCreateBinaryFolderForCiTaskName()
    dependsOn("desktop:app:$createBinariesForCi")
    val skipAndroidBuild = System.getenv("SKIP_ANDROID_BUILD")
        ?.toBoolean()
        ?: false
    if (!skipAndroidBuild) {
        dependsOn("android:app:$createBinariesForCi")
    }
    val shouldGenerateChangelog = true
    if (shouldGenerateChangelog) {
        dependsOn(createChangeNoteForCi)
    }
}

// ======= end of GitHub action stuff
