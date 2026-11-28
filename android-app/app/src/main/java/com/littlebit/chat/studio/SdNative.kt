package com.littlebit.chat.studio

internal object SdNative {
    init { System.loadLibrary("sd_jni") }
    external fun prepare()
    external fun status(): String
    /** phase, step, total, requested — see [ImageProgress]. */
    external fun progress(): IntArray
    external fun cancel()
    /** Last native SD_LOG_ERROR message, or an empty string. */
    external fun lastError(): String
    /** Cancels active work and releases the cached native context. */
    external fun unload()
    external fun render(files: Array<String>, prompt: String, negative: String, width: Int, height: Int,
                        steps: Int, strength: Float, seed: Long, turbo: Boolean, photo: ByteArray?, mask: ByteArray?,
                        taesdPath: String?): ByteArray
}
