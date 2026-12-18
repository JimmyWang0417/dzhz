package com.xjtu.toolbox.platform

/** A disabled entry cancels only that task. Other registrations are left untouched. */
data class DeferredTask(val id: Int, val name: String, val intervalMs: Long, val enabled: Boolean)
