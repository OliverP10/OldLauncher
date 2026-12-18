package com.oldlauncher.app

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.util.SizeF
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil

/** Size of one home page tile including its gap, at the normal icon size. */
const val TILE_DP = 184

/** The gap between tiles. */
const val TILE_GAP_DP = 12

class WidgetChoice(val info: AppWidgetProviderInfo, val label: String, val appLabel: String, val preview: Bitmap?)

/** Shows other apps' widgets. */
class Widgets(private val context: Context) {
    private val manager = AppWidgetManager.getInstance(context)
    private val host = AppWidgetHost(context, HOST_ID)

    fun startListening() {
        // The system can refuse if the widgets' saved contents are too large. They catch up on their next update.
        runCatching { host.startListening() }.onFailure { Log.w("Widgets", "Could not start", it) }
    }

    fun stopListening() {
        runCatching { host.stopListening() }.onFailure { Log.w("Widgets", "Could not stop", it) }
    }

    /** Every widget that can go on a home screen. */
    suspend fun choices(): List<WidgetChoice> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        manager.getInstalledProvidersForProfile(Process.myUserHandle())
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .map { info ->
                val packageName = info.provider.packageName
                val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString() }
                val picture = runCatching { info.loadPreviewImage(context, 0) ?: info.loadIcon(context, 0) }
                WidgetChoice(
                    info = info,
                    label = info.loadLabel(pm),
                    appLabel = app.getOrDefault(packageName),
                    preview = picture.getOrNull()?.let(::thumbnail),
                )
            }
            .sortedWith(compareBy({ it.appLabel.lowercase() }, { it.label.lowercase() }))
    }

    private fun thumbnail(picture: Drawable): Bitmap? = runCatching {
        val width = picture.intrinsicWidth.coerceAtLeast(1)
        val height = picture.intrinsicHeight.coerceAtLeast(1)
        val scale = minOf(1f, THUMBNAIL_PX.toFloat() / maxOf(width, height))
        picture.toBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
    }.getOrNull()

    private fun info(widgetId: Int): AppWidgetProviderInfo? = manager.getAppWidgetInfo(widgetId)

    /** Opens the app the widget belongs to. False if it can't be opened. */
    fun openApp(widgetId: Int): Boolean {
        val packageName = info(widgetId)?.provider?.packageName ?: return false
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** The widget's name, or null if its app has been removed. */
    fun label(widgetId: Int): String? = info(widgetId)?.loadLabel(context.packageManager)

    fun allocate(): Int = host.allocateAppWidgetId()

    fun bind(widgetId: Int, info: AppWidgetProviderInfo): Boolean =
        manager.bindAppWidgetIdIfAllowed(widgetId, info.profile, info.provider, null)

    /** Android's own question asking whether this app may show widgets. */
    fun bindQuestion(widgetId: Int, info: AppWidgetProviderInfo): Intent =
        Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile)

    fun mustConfigure(info: AppWidgetProviderInfo): Boolean {
        if (info.configure == null) return false
        val optional = Build.VERSION.SDK_INT >= 28 &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL != 0
        return !optional
    }

    /** Opens the widget's own setup screen, such as choosing a city. The answer goes to onActivityResult. */
    fun configure(activity: Activity, widgetId: Int, requestCode: Int) {
        val options = if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle()
        } else {
            null
        }
        host.startAppWidgetConfigureActivityForResult(activity, widgetId, 0, requestCode, options)
    }

    /** A starting size, in tiles, that gives the widget about the room it asks for. */
    fun startingSpan(info: AppWidgetProviderInfo, iconScale: Float): Span {
        val density = context.resources.displayMetrics.density
        fun tiles(px: Int) = ceil(px / density / (TILE_DP * iconScale)).toInt()
        return Span(tiles(info.minWidth).coerceIn(2, 4), tiles(info.minHeight).coerceIn(1, 3))
    }

    /** A starting size for showing the widget, in tiles at the normal icon size. */
    fun startingSpan(widgetId: Int): Span = info(widgetId)?.let { startingSpan(it, 1f) } ?: Span(2, 1)

    /** The size, in dp, of a widget given [span] tiles at the normal icon size, as it would be on the page. */
    fun sizeOf(span: Span): Pair<Int, Int> {
        fun length(count: Int) = count * TILE_DP - TILE_GAP_DP
        return length(span.columns) to length(span.rows)
    }

    fun createView(context: Context, widgetId: Int): AppWidgetHostView? =
        info(widgetId)?.let { host.createView(context, widgetId, it) }

    fun setSize(view: AppWidgetHostView, widthDp: Int, heightDp: Int) {
        if (Build.VERSION.SDK_INT >= 31) {
            view.updateAppWidgetSize(Bundle(), listOf(SizeF(widthDp.toFloat(), heightDp.toFloat())))
        } else {
            @Suppress("DEPRECATION")
            view.updateAppWidgetSize(null, widthDp, heightDp, widthDp, heightDp)
        }
    }

    fun delete(widgetId: Int) = host.deleteAppWidgetId(widgetId)

    /** Lets go of widgets that aren't on the page, such as ones abandoned halfway through being added. */
    fun prune(config: Config) {
        val used = config.items.mapNotNull {
            when (it) {
                is Widget -> it.widgetId
                is WidgetButton -> it.widgetId
                else -> null
            }
        }.toSet()
        host.appWidgetIds.filterNot { it in used }.forEach(::delete)
    }

    private companion object {
        const val HOST_ID = 1
        const val THUMBNAIL_PX = 360
    }
}
