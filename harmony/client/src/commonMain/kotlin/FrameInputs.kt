package com.xjtu.toolbox.harmony

/** One lane per surface. Only numeric state can be overwritten before the next event. */
internal class FrameInputs(private val send: (Map<String, Float>) -> Unit) {
    private val pending = linkedMapOf<String, Float>()

    fun number(name: String, value: Float): Boolean {
        if (!value.isFinite()) return false
        val first = pending.isEmpty()
        pending[name] = value
        return first
    }

    fun flush() {
        if (pending.isEmpty()) return
        send(pending)
        pending.clear()
    }
}

/** A camera callback and its consumer both run on the UI thread. */
internal class FrameSlot {
    private var queued = false

    fun offer(copyAndSend: () -> Boolean) {
        if (queued) return
        queued = true
        var sent = false
        try {
            sent = copyAndSend()
        } finally {
            if (!sent) queued = false
        }
    }

    fun consumed() { queued = false }
}
