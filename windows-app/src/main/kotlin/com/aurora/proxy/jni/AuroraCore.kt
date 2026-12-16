package com.aurora.proxy.jni

import com.aurora.proxy.platform.DesktopPlatform
import java.io.File

object AuroraCore {

    init {
        loadNativeLibrary()
    }

    private fun loadNativeLibrary() {
        val outFile = File(DesktopPlatform.binDir, "aurora_jni.dll")
        val stampFile = File(DesktopPlatform.binDir, "aurora_jni.ver")
        val expectedVer = "0.3.0"
        val needExtract = !outFile.exists() || !stampFile.exists() ||
            runCatching { stampFile.readText(Charsets.UTF_8).trim() }.getOrNull() != expectedVer
        if (needExtract) {
            val stream = AuroraCore::class.java.getResourceAsStream("/native/aurora_jni.dll")
            if (stream != null) {
                stream.use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output, 8192)
                    }
                }
                runCatching { stampFile.writeText(expectedVer, Charsets.UTF_8) }
            }
        }
        if (outFile.exists()) {
            System.load(outFile.absolutePath)
        } else {
            System.loadLibrary("aurora_jni")
        }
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

    fun init(storagePath: String): Result<String> = runCatching { nativeInit(storagePath) }
    fun import(text: String): Result<String> = runCatching { nativeImport(text) }
    fun addProfile(profileJson: String): Result<String> = runCatching { nativeAddProfile(profileJson) }
    fun removeProfile(index: Int): Result<String> = runCatching { nativeRemoveProfile(index) }
    fun activate(index: Int): Result<String> = runCatching { nativeActivate(index) }
    fun deactivate(): Result<String> = runCatching { nativeDeactivate() }
    fun snapshot(): Result<String> = runCatching { nativeSnapshot() }
    fun updateConfig(configJson: String): Result<String> = runCatching { nativeUpdateConfig(configJson) }
    fun saveProfiles(): Result<String> = runCatching { nativeSaveProfiles() }
}
