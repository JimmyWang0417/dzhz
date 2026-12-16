package com.xjtu.toolbox.platform

// The test build must never open a real credential store.
actual fun elapsedRealtimeMs() = System.nanoTime() / 1_000_000L
actual fun stableDeviceFingerprintFields() = listOf("synthetic-device")
actual fun secureKeyValueStore(name: String, legacyFallbackName: String?): KeyValueStore =
    error("Tests must supply an in-memory store")
actual fun wipeSecureStore(name: String): Unit = error("No real stores in tests")
