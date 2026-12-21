package com.oldlauncher.app

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class App : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    lateinit var store: Store
        private set
    lateinit var photos: Photos
        private set
    lateinit var apps: Apps
        private set
    lateinit var battery: Battery
        private set
    lateinit var widgets: Widgets
        private set
    lateinit var sos: Sos
        private set
    lateinit var siteIcons: SiteIcons
        private set
    lateinit var callVolume: CallVolume
        private set

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        photos = Photos(this)
        apps = Apps(this, store, scope)
        battery = Battery(this, store, scope)
        widgets = Widgets(this)
        sos = Sos(this, store, scope)
        siteIcons = SiteIcons(store, photos, scope)
        callVolume = CallVolume(this, store, scope)
    }
}

val Context.app: App get() = applicationContext as App

/** What to call this device when talking to the person using it. */
val Context.deviceName: String
    get() = if (resources.configuration.smallestScreenWidthDp >= 600) "tablet" else "phone"
