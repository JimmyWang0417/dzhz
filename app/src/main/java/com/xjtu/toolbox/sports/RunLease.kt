package com.xjtu.toolbox.sports

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import java.util.UUID

/** One in-process owner. Neither a delayed service command nor an old stop action can acquire a lease. */
@MainThread
internal object RunLease {
    private val main = Handler(Looper.getMainLooper())
    private class Owner(val changed: (Boolean) -> Unit) {
        val token = UUID.randomUUID().toString()
        var service: RunKeepAliveService? = null
        val startupTimeout = Runnable { finish(token) }
    }

    private var current: Owner? = null

    fun start(context: Context, onActive: (Boolean) -> Unit): () -> Unit {
        val app = context.applicationContext
        val owner = Owner(onActive)
        val previous = current
        current = owner
        previous?.let { release(it) }
        if (current !== owner) return {}
        main.postDelayed(owner.startupTimeout, 10_000)
        // Only started from the visible reader. A quick exit may invalidate the request before delivery.
        val launched = try {
            precise(app) && app.startService(Intent(app, RunKeepAliveService::class.java).setAction(owner.token)) != null
        } catch (_: RuntimeException) {
            false
        }
        if (!launched) finish(owner.token)
        return { finish(owner.token) }
    }

    fun precise(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun pending(token: String): Boolean = current?.let { it.token == token && it.service == null } == true

    fun activated(token: String, service: RunKeepAliveService) {
        val owner = current?.takeIf { it.token == token } ?: return
        main.removeCallbacks(owner.startupTimeout)
        owner.service = service
        owner.changed(true)
    }

    fun finish(token: String) {
        val owner = current?.takeIf { it.token == token } ?: return
        current = null
        release(owner)
    }

    private fun release(owner: Owner) {
        main.removeCallbacks(owner.startupTimeout)
        owner.service?.shutdown()
        owner.changed(false)
    }
}
