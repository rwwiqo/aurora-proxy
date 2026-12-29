package com.aurora.proxy.jni

import com.aurora.proxy.platform.DesktopPlatform
import java.io.File

object AuroraCore {

    init {
        loadNativeLibrary()
    }

    private fun loadNativeLibrary() {
        val expectedVer = "1.1.0"
        val resourceName = if (DesktopPlatform.isWindows) "aurora_jni.dll" else "libaurora_jni.so"
        val versionedName = if (DesktopPlatform.isWindows) {
            "aurora_jni_$expectedVer.dll"
        } else {
            "libaurora_jni_$expectedVer.so"
        }
        val outFile = File(DesktopPlatform.binDir, versionedName)
        val stampFile = File(DesktopPlatform.binDir, "aurora_jni_$expectedVer.ver")

        // Best-effort cleanup of older versioned native libs
        runCatching {
            DesktopPlatform.binDir.listFiles()?.forEach { f ->
                val n = f.name
                if ((n.startsWith("aurora_jni") || n.startsWith("libaurora_jni")) &&
                    n != versionedName && n != stampFile.name
                ) {
                    runCatching { f.delete() }
                }
            }
        }

        val resourceBytes = AuroraCore::class.java.getResourceAsStream("/native/$resourceName")
            ?.use { it.readBytes() }

        val expectedStamp = if (resourceBytes != null) {
            val crc = java.util.zip.CRC32().apply { update(resourceBytes) }.value
            "$expectedVer:${resourceBytes.size}:$crc"
        } else {
            expectedVer
        }

        val needExtract = resourceBytes != null && (
            !outFile.exists() ||
                outFile.length() != resourceBytes.size.toLong() ||
                runCatching { stampFile.readText(Charsets.UTF_8).trim() }.getOrNull() != expectedStamp
            )

        var targetFile = outFile
        if (needExtract && resourceBytes != null) {
            val extracted = runCatching {
                val tmpFile = File(DesktopPlatform.binDir, "$versionedName.tmp.${ProcessHandle.current().pid()}")
                tmpFile.writeBytes(resourceBytes)
                try {
                    java.nio.file.Files.move(
                        tmpFile.toPath(),
                        outFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: Exception) {
                    java.nio.file.Files.move(
                        tmpFile.toPath(),
                        outFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING
                    )
                }
                runCatching { stampFile.writeText(expectedStamp, Charsets.UTF_8) }
                true
            }.getOrDefault(false)
            if (!extracted) {
                // File may be locked by another running instance on Windows; extract to a PID-scoped copy.
                val pid = ProcessHandle.current().pid()
                val fallbackName = if (DesktopPlatform.isWindows) {
                    "aurora_jni_${expectedVer}_$pid.dll"
                } else {
                    "libaurora_jni_${expectedVer}_$pid.so"
                }
                val fallbackFile = File(DesktopPlatform.binDir, fallbackName)
                runCatching {
                    fallbackFile.writeBytes(resourceBytes)
                    fallbackFile.deleteOnExit()
                    targetFile = fallbackFile
                }
            }
        }
        if (targetFile.exists()) {
            System.load(targetFile.absolutePath)
            return
        }
        if (DesktopPlatform.isLinux) {
            val devCandidates = listOf(
                File("src/main/resources/native/$resourceName"),
                File("../rust-jni/target/release/$resourceName"),
                File("rust-jni/target/release/$resourceName")
            )
            val found = devCandidates.firstOrNull { it.exists() }
            if (found != null) {
                System.load(found.absolutePath)
                return
            }
        }
        System.loadLibrary("aurora_jni")
    }

    @JvmStatic external fun nativeInit(storagePath: String): String
    @JvmStatic external fun nativeImport(text: String): String
    @JvmStatic external fun nativeAddProfile(profileJson: String): String
    @JvmStatic external fun nativeRemoveProfile(index: Int): String
    @JvmStatic external fun nativeActivate(index: Int): String
    @JvmStatic external fun nativeDeactivate(): String
    @JvmStatic external fun nativeSnapshot(): String
    @JvmStatic external fun nativeUpdateConfig(configJson: String): String
    @JvmStatic external fun nativeSaveProfiles(): String
    @JvmStatic external fun freeString(ptr: Long)
    @JvmStatic external fun nativeTrayStart(stateJson: String, iconArgb: ByteArray, width: Int, height: Int): Boolean
    @JvmStatic external fun nativeTrayUpdate(stateJson: String, iconArgb: ByteArray, width: Int, height: Int): Boolean
    @JvmStatic external fun nativeTrayPollEvent(timeoutMs: Int): String?
    @JvmStatic external fun nativeTrayStop()

    fun init(storagePath: String): Result<String> = runCatching { nativeInit(storagePath) }
    fun import(text: String): Result<String> = runCatching { nativeImport(text) }
    fun addProfile(profileJson: String): Result<String> = runCatching { nativeAddProfile(profileJson) }
    fun removeProfile(index: Int): Result<String> = runCatching { nativeRemoveProfile(index) }
    fun activate(index: Int): Result<String> = runCatching { nativeActivate(index) }
    fun deactivate(): Result<String> = runCatching { nativeDeactivate() }
    fun snapshot(): Result<String> = runCatching { nativeSnapshot() }
    fun updateConfig(configJson: String): Result<String> = runCatching { nativeUpdateConfig(configJson) }
    fun saveProfiles(): Result<String> = runCatching { nativeSaveProfiles() }

    fun trayStart(stateJson: String, iconArgb: ByteArray, width: Int, height: Int): Boolean =
        runCatching { nativeTrayStart(stateJson, iconArgb, width, height) }.getOrDefault(false)

    fun trayUpdate(stateJson: String, iconArgb: ByteArray, width: Int, height: Int): Boolean =
        runCatching { nativeTrayUpdate(stateJson, iconArgb, width, height) }.getOrDefault(false)

    fun trayPollEvent(timeoutMs: Int = 2000): String? =
        runCatching { nativeTrayPollEvent(timeoutMs) }.getOrNull()

    fun trayStop() {
        runCatching { nativeTrayStop() }
    }
}
