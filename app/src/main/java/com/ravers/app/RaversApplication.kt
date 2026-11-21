package com.ravers.app

import android.app.Application
import com.ravers.app.features.party.PartyRepository
import com.ravers.app.services.PartyService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class RaversApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        PartyRepository.install(File(filesDir, "parties-cache.json"), PartyService(), PartyService.Companion::posterUrl)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { PartyRepository.refresh() }
    }

    companion object {
        lateinit var instance: RaversApplication
            private set
    }
}
