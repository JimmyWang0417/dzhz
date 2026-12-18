package platform.Foundation

// LaTeX 1.6.3 uses only lock()/unlock() around its Native Skia typeface cache.
// Drop this mapping when the upstream Native renderer no longer imports NSLock.
internal fun NSLock() = kotlinx.atomicfu.locks.reentrantLock()
