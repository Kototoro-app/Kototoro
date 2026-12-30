package org.skepsun.kototoro.reader.translate.domain

/** The small engine in `cpp/smartzoom` that runs the smart zoom detector in Pure, which has no ONNX runtime. */
internal object SmartZoomNative {

    init {
        System.loadLibrary("smart_zoom")
    }

    /** Returns 0 for a file it cannot read; [free] what it returns otherwise. */
    external fun load(file: ByteArray): Long

    /** Fills [scores] and [edges] as described in `SmartZoomGrid`; false if that failed. */
    external fun run(
        handle: Long,
        input: FloatArray,
        width: Int,
        height: Int,
        scores: FloatArray,
        edges: FloatArray,
    ): Boolean

    external fun free(handle: Long)
}
