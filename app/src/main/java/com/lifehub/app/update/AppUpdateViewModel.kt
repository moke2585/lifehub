package com.lifehub.app.update

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.lifehub.app.LifeHubApplication
import kotlinx.coroutines.flow.StateFlow

class AppUpdateViewModel(application: Application) : AndroidViewModel(application) {

    private val manager = (application as LifeHubApplication).appUpdateManager

    val state: StateFlow<AppUpdateState> = manager.state

    fun check(force: Boolean = true) {
        manager.check(force)
    }

    fun downloadAndInstall() {
        manager.downloadAndInstall()
    }
}
