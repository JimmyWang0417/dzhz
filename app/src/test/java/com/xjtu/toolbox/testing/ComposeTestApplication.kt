package com.xjtu.toolbox.testing

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import org.robolectric.Shadows.shadowOf

class ComposeTestApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The activity launched by createComposeRule() belongs only to the Robolectric app.
        shadowOf(packageManager).addOrUpdateActivity(ActivityInfo().also {
            it.name = ComponentActivity::class.java.name
            it.packageName = packageName
            it.applicationInfo = applicationInfo
            it.flags = ActivityInfo.FLAG_HARDWARE_ACCELERATED
            it.theme = android.R.style.Theme_Material_Light_NoActionBar
        })
    }
}
