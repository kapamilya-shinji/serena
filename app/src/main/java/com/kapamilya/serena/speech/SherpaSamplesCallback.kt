package com.kapamilya.serena.speech

/**
 * The audio callback handed to sherpa-onnx's OfflineTts.generateWithCallback (5.15.3).
 *
 * sherpa-onnx's native code looks up a method named invoke with the exact JVM signature
 * ([F)Ljava/lang/Integer; on the object it is given. A Kotlin lambda is compiled (Kotlin 2 and D8)
 * into a class that only has invoke(Object), so that lookup failed and Android stopped Serena
 * ("JNI NewFloatArray called with pending exception NoSuchMethodError"). A real class that implements
 * (FloatArray) -> Int has the typed invoke method the native code needs.
 *
 * [onSamples] returns true to keep going and false to stop the synthesis.
 */
class SherpaSamplesCallback(private val onSamples: (FloatArray) -> Boolean) : (FloatArray) -> Int {
    override fun invoke(samples: FloatArray): Int = if (onSamples(samples)) 1 else 0
}
