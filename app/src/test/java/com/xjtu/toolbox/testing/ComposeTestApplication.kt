package com.xjtu.toolbox.testing

import android.app.Application
import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import com.xjtu.toolbox.platform.initAndroidPlatform
import org.robolectric.Shadows.shadowOf

class ComposeTestApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // 主题这类单例第一次用到就读存储。不在这里初始化，测试就要靠同进程里更早跑的那个，换个顺序就挂
        initAndroidPlatform(this)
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
