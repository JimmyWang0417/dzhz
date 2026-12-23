package com.xjtu.toolbox.agent.rive

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import app.rive.RiveFileSource
import com.xjtu.toolbox.R
import com.xjtu.toolbox.agent.PidaiRigHost

/** 启动时按开关装上 Rive 渲染器。开关默认关，由 [PidaiRiveLabActivity] 写。 */
class PidaiRiveInstaller : ContentProvider() {
    override fun onCreate(): Boolean {
        val context = context ?: return false
        applySetting(context)
        return true
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        private const val PREFS = "pidai_rive"
        private const val KEY = "enabled"

        fun isEnabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

        /** 存盘成功才切换，返回是否成功；否则当场看着关了、下次启动又开。 */
        fun setEnabled(context: Context, on: Boolean): Boolean {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).commit()
            if (saved) applySetting(context)
            return saved
        }

        /** 按已保存的开关设置渲染器。 */
        fun applySetting(context: Context) {
            PidaiRigHost.renderer =
                if (isEnabled(context)) PidaiRiveRenderer(RiveFileSource.RawRes(R.raw.pidai_rig, context.resources)) else null
        }
    }
}
