package org.skepsun.kototoro.video.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Register ownership before Main.immediate can execute the block or its finally clause. */
internal fun CoroutineScope.launchOnlineSubtitleRequest(
    register: (Job) -> Unit,
    block: suspend CoroutineScope.() -> Unit,
) {
    val job = launch(start = CoroutineStart.LAZY, block = block)
    register(job)
    job.start()
}
