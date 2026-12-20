package com.nocapocket.android.nativebridge

import java.io.File

/**
 * JNI bridge for running quantized GGUF open-weight models directly on Android CPU/Vulkan
 * via llama.cpp (libllama_android.so). Falls back cleanly if native .so libraries are not bundled.
 */
object NativeLlamaBridge {

    private var nativeLoaded = false

    init {
        nativeLoaded = try {
            System.loadLibrary("llama_android")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun isNativeLibraryAvailable(): Boolean = nativeLoaded

    fun verifyGgufCheckpoint(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        return try {
            file.inputStream().use { input ->
                val magic = ByteArray(4)
                val read = input.read(magic)
                // Standard GGUF binary header magic bytes: "GGUF"
                read == 4 && String(magic, Charsets.US_ASCII) == "GGUF"
            }
        } catch (_: Exception) {
            false
        }
    }

    external fun nativeLoadModel(modelPath: String, threads: Int, contextLength: Int): Long
    external fun nativeGenerate(handle: Long, prompt: String, maxTokens: Int): String
    external fun nativeFreeModel(handle: Long)
}
