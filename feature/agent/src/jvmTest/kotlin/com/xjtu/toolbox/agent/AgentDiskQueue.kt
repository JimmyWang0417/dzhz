package com.xjtu.toolbox.agent

import kotlinx.coroutines.job

/**
 * 等小岱的写盘队列做完。队列各测试共用，做完一件还要回主线程一趟：
 * 这时换掉或撤掉 `Dispatchers.Main`，它会在后台抛异常，算到后面不相干的测试头上。
 * [step] 每轮先跑一次，用来推动不会自己往前走的主线程调度器。
 */
internal fun awaitAgentDisk(step: () -> Unit = {}) {
    val deadline = System.currentTimeMillis() + 3_000
    while (System.currentTimeMillis() < deadline) {
        step()
        if (AgentViewModel.diskScope.coroutineContext.job.children.none()) return
        Thread.sleep(5)
    }
}
