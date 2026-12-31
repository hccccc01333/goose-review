package com.gooseassist.perception

import org.opencv.android.OpenCVLoader
import org.opencv.core.Core

/** Configure the process before any sensor starts. Never resize TBB's global pool during inference.
 * Sensors already have independent bounded workers; native kernels run sequentially within each.
 * The retained 2026-12-07/08 crashes both entered TBB from badge connected-component analysis.
 */
object OpenCvRuntime {
    @Volatile private var ready=false
    @Synchronized fun ensureReady() {
        if(ready)return
        check(OpenCVLoader.initLocal()) {"OpenCV initialization failed"}
        Core.setNumThreads(1)
        ready=true
    }
}
