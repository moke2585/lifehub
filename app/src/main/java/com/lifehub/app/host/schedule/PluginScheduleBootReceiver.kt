package com.lifehub.app.host.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.lifehub.app.LifeHubApplication

/** 开机或宿主更新后重建所有定时任务闹钟；闹钟本身不会跨重启保留。 */
class PluginScheduleBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val app = context.applicationContext as? LifeHubApplication ?: return
        val pending = goAsync()
        app.pluginScheduleManager.syncAllAsync { pending.finish() }
    }
}
