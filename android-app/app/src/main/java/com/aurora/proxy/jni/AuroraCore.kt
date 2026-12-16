package com.aurora.proxy.jni

object AuroraCore {
    private const val TAG = "AuroraCore"

    init {
        System.loadLibrary("aurora_jni")
        System.loadLibrary("aurora_bridge")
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