package com.ravers.app

import android.app.Application

class RaversApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: RaversApplication
            private set
    }
}
