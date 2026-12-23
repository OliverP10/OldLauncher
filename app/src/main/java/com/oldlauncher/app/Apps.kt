package com.oldlauncher.app

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.util.DisplayMetrics
import android.os.Process
import android.os.UserHandle
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.util.Log
import android.widget.Toast
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppEntry(val component: String, val packageName: String, val label: String, val icon: Bitmap)

/** The apps installed on the phone, kept up to date as they are added and removed. */
class Apps(private val context: Context, private val store: Store, scope: CoroutineScope) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val refreshes = Channel<Unit>(Channel.CONFLATED)

    private val _all = MutableStateFlow<List<AppEntry>>(emptyList())
    val all: StateFlow<List<AppEntry>> = _all.asStateFlow()

    init {
        launcherApps.registerCallback(object : LauncherApps.Callback() {
            override fun onPackageAdded(packageName: String, user: UserHandle) = refresh()
            override fun onPackageRemoved(packageName: String, user: UserHandle) = refresh()
            override fun onPackageChanged(packageName: String, user: UserHandle) = refresh()
            override fun onPackagesAvailable(names: Array<String>, user: UserHandle, replacing: Boolean) = refresh()
            override fun onPackagesUnavailable(names: Array<String>, user: UserHandle, replacing: Boolean) = refresh()
        })
        scope.launch(Dispatchers.IO) {
            for (request in refreshes) {
                runCatching {
                    val apps = load()
                    if (store.needsStarterApps && apps.isNotEmpty()) seed(apps)
                    _all.value = apps
                }.onFailure { Log.e("Apps", "Could not list apps", it) }
            }
        }
        refresh()
    }

    fun refresh() {
        refreshes.trySend(Unit)
    }

    private fun load(): List<AppEntry> =
        launcherApps.getActivityList(null, Process.myUserHandle())
            .filter { it.applicationInfo.packageName != context.packageName }
            .map {
                AppEntry(
                    component = it.componentName.flattenToString(),
                    packageName = it.applicationInfo.packageName,
                    label = it.label.toString(),
                    icon = it.getIcon(DisplayMetrics.DENSITY_XXXHIGH).toBitmap(ICON_PX, ICON_PX),
                )
            }
            .sortedBy { it.label.lowercase() }

    /** Starts the page with the most useful apps that are installed, and leaves Android's settings out of All apps. */
    private fun seed(apps: List<AppEntry>) {
        val pm = context.packageManager
        fun handler(action: String) = Intent(action).resolveActivity(pm)?.packageName
        val canPhone = Reach.canPhone(context)
        val starters = listOfNotNull(
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage.takeIf { canPhone },
            Telephony.Sms.getDefaultSmsPackage(context).takeIf { canPhone },
            handler(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
            CHROME,
        ).distinct()
        store.update { config ->
            config.copy(
                items = starters.mapNotNull { pkg ->
                    apps.find { it.packageName == pkg }?.let { AppLink(it.component) }
                },
                hiddenPackages = setOfNotNull(handler(Settings.ACTION_SETTINGS)),
            )
        }
        store.markSeeded()
    }

    fun launch(app: AppEntry) {
        try {
            launcherApps.startMainActivity(
                ComponentName.unflattenFromString(app.component), Process.myUserHandle(), null, null,
            )
        } catch (e: ActivityNotFoundException) {
            launchFailed(app, e)
        } catch (e: SecurityException) {
            launchFailed(app, e)
        }
    }

    /** Opens [app] as if for the first time, at its first screen, whatever was open in it. Returns whether it could. */
    fun launchAfresh(app: AppEntry): Boolean = runCatching {
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: return false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }.onFailure { Log.w("Apps", "Could not open ${app.component} afresh", it) }.isSuccess

    private fun launchFailed(app: AppEntry, e: Exception) {
        Log.w("Apps", "Could not open ${app.component}", e)
        Toast.makeText(context, "${app.label} can't be opened", Toast.LENGTH_LONG).show()
        refresh()
    }

    private companion object {
        const val ICON_PX = 320
    }
}

/** Finds a saved app, allowing for updates that rename its opening screen. */
fun List<AppEntry>.findSaved(component: String): AppEntry? =
    find { it.component == component } ?: find { it.packageName == component.substringBefore('/') }
