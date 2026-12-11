package com.lifehub.app.host.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lifehub.app.LifeHubApplication

/** 定时任务闹钟的接收端：把到点回调交给 [PluginScheduleManager] 在后台线程执行。 */
class PluginScheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pluginId = intent.getStringExtra(EXTRA_PLUGIN_ID) ?: return
        val app = context.applicationContext as? LifeHubApplication ?: return
        val pending = goAsync()
        app.pluginScheduleManager.fireAsync(pluginId) { pending.finish() }
    }

    companion object {
        const val EXTRA_PLUGIN_ID = "pluginId"
    }
}
