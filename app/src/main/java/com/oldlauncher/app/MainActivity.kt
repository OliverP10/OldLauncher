package com.oldlauncher.app

import android.Manifest
import android.appwidget.AppWidgetProviderInfo
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.oldlauncher.app.ui.AllAppsScreen
import com.oldlauncher.app.ui.CallScreen
import com.oldlauncher.app.ui.ControlsScreen
import com.oldlauncher.app.ui.HomeScreen
import com.oldlauncher.app.ui.LauncherTheme
import com.oldlauncher.app.ui.Page
import com.oldlauncher.app.ui.SettingsScreen
import com.oldlauncher.app.ui.SosScreen
import com.oldlauncher.app.helper.Helper
import java.util.UUID
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data object AllApps : Screen

    /** Big volume and brightness buttons, opened from their tile. */
    data object Controls : Screen
    data class Call(val person: Person) : Screen

    /** The home page, with buttons to change the size of one widget, or of the volume and brightness buttons. */
    data class Resize(val itemId: String) : Screen

    /** The home page being edited: its tiles are ready to be moved around and resized. */
    data object Arrange : Screen

    /** Opens on [start], or the menu if null. */
    data class Settings(val start: Page? = null) : Screen
}

/** [forButton] when it is wanted for one of its buttons, rather than to show on the page. */
private class NewWidget(val id: Int, val info: AppWidgetProviderInfo, val forButton: Boolean)

class Navigation : ViewModel() {
    var screen by mutableStateOf<Screen>(Screen.Home)
    var homePresses by mutableIntStateOf(0)
    var leftAt = 0L

    /** While editing the page, the item last opened, and what was on the page before something was added. */
    var focus by mutableStateOf<String?>(null)
    var before by mutableStateOf<Set<String>?>(null)
}

class MainActivity : ComponentActivity() {
    private val nav: Navigation by viewModels()

    /** The widget being added, while Android or the widget's app is asking about it. */
    private var newWidget: NewWidget? = null

    /** Asked for the first time the helper starts, if the carer hasn't allowed it already. */
    private val askForMicrophone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) Helper.start(this)
        else Toast.makeText(this, "The helper needs the microphone to hear you", Toast.LENGTH_LONG).show()
    }

    private val askToBind = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) configureNewWidget() else dropNewWidget()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.widgets.prune(app.store.config.value)
        if (savedInstanceState == null) takeSharedLink(intent)
        setContent { Launcher() }
    }

    /** Pressing the Home button always leads back to the top of the home page, and closes settings. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (takeSharedLink(intent)) return
        nav.screen = Screen.Home
        nav.homePresses++
    }

    /** Handles "Add to home page" in a browser's share menu. */
    private fun takeSharedLink(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_SEND) return false
        val url = intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::urlIn)
        if (url == null) {
            Toast.makeText(this, "There is no web address in that", Toast.LENGTH_LONG).show()
            return true
        }
        val name = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
        val link = WebLink(UUID.randomUUID().toString(), name, url)
        openSettings(Page.Edit(link))
        nav.leftAt = SystemClock.elapsedRealtime() // So that coming back after a while doesn't close this again.
        return true
    }

    private fun openSettings(start: Page? = null) {
        app.store.markSetUp()
        nav.screen = Screen.Settings(start)
    }

    override fun onStart() {
        super.onStart()
        // Short trips out, such as choosing a photo, may come back to settings. Longer ones close them.
        val away = SystemClock.elapsedRealtime() - nav.leftAt
        if (nav.leftAt > 0 && away > CLOSE_SETTINGS_MS) nav.screen = Screen.Home
        app.apps.refresh()
        app.battery.launcherVisible = true
        app.widgets.startListening()
    }

    override fun onStop() {
        nav.leftAt = SystemClock.elapsedRealtime()
        app.battery.launcherVisible = false
        app.widgets.stopListening()
        super.onStop()
    }

    // Adding a widget takes up to three steps: Android's permission, the widget's own setup, then the page.

    private fun addWidget(info: AppWidgetProviderInfo, forButton: Boolean) {
        val widget = NewWidget(app.widgets.allocate(), info, forButton)
        newWidget = widget
        if (app.widgets.bind(widget.id, info)) configureNewWidget()
        else askToBind.launch(app.widgets.bindQuestion(widget.id, info))
    }

    private fun configureNewWidget() {
        val widget = newWidget ?: return
        if (!app.widgets.mustConfigure(widget.info)) return placeNewWidget()
        try {
            app.widgets.configure(this, widget.id, CONFIGURE_WIDGET)
        } catch (e: ActivityNotFoundException) {
            widgetFailed(e)
        } catch (e: SecurityException) {
            widgetFailed(e)
        }
    }

    private fun widgetFailed(e: Exception) {
        Log.w("MainActivity", "Widget setup could not open", e)
        Toast.makeText(this, "That widget couldn't be added", Toast.LENGTH_LONG).show()
        dropNewWidget()
    }

    @Deprecated("Widget setup screens can only answer this way")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CONFIGURE_WIDGET) if (resultCode == RESULT_OK) placeNewWidget() else dropNewWidget()
    }

    private fun placeNewWidget() {
        val widget = newWidget ?: return
        newWidget = null
        if (widget.forButton) {
            nav.screen = Screen.Settings(Page.PickButton(widget.id, null))
            return
        }
        val size = app.widgets.startingSpan(widget.info, app.store.config.value.iconScale)
        val item = Widget("widget:${widget.id}", widget.id, size.columns, size.rows)
        app.store.update { it.with(item) }
        nav.screen = Screen.Resize(item.id)
    }

    private fun dropNewWidget() {
        newWidget?.let { app.widgets.delete(it.id) }
        newWidget = null
    }

    /** The Help button by the clock, and Try the helper in its settings. */
    private fun toggleHelper() {
        when {
            Helper.isOn -> Helper.stop(this, "the Help button")
            app.store.geminiKey.isBlank() ->
                Toast.makeText(this, "The helper needs setting up first, in carer settings", Toast.LENGTH_LONG).show()
            !has(Manifest.permission.RECORD_AUDIO) -> askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            else -> Helper.start(this)
        }
    }

    private fun contact(person: Person) {
        lifecycleScope.launch {
            val called = Reach.start(this@MainActivity, person, person.method)
            // Better to open the chat than do nothing, if the call can't start by itself. The helper says so itself
            // when it can't press call. Without it, this is said first, as it can't be shown once WhatsApp is open.
            if (!called && person.method.isWhatsAppCall && !WhatsAppHelper.isRunning) {
                Toast.makeText(this@MainActivity, "Tap the call button at the top of WhatsApp", Toast.LENGTH_LONG).show()
            }
            val chat = !called && person.method.isWhatsAppCall &&
                Reach.start(this@MainActivity, person, Method.WHATSAPP_MESSAGE)
            if (!called && !chat) {
                Toast.makeText(this@MainActivity, "${person.name} can't be called from here", Toast.LENGTH_LONG).show()
            }
        }
    }

    @Composable
    private fun Launcher() {
        val store = app.store
        val config by store.config.collectAsStateWithLifecycle()
        val setUp by store.setUp.collectAsStateWithLifecycle()
        val apps by app.apps.all.collectAsStateWithLifecycle()
        val battery by app.battery.info.collectAsStateWithLifecycle()
        val sos by app.sos.state.collectAsStateWithLifecycle()
        val screen = nav.screen
        val home = {
            nav.screen = Screen.Home
            nav.focus = null
            nav.before = null
        }
        // Changing a size is part of editing the page, so it goes back to that afterwards.
        val editPage = { nav.screen = Screen.Arrange }
        val sosShowing = sos !is SosState.Idle

        LaunchedEffect(config.dark, sosShowing) {
            val clear = android.graphics.Color.TRANSPARENT
            val style =
                if (config.dark || sosShowing) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
            enableEdgeToEdge(style, style)
        }
        LaunchedEffect(sosShowing) {
            if (sosShowing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        // Carers get normal-sized text, as settings hold far more than the home page does.
        val scale = if (screen is Screen.Settings && !sosShowing) 1f else config.textScale
        LauncherTheme(config.dark, scale) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                // Replaces the other screens, so a screen reader can't wander off into them.
                if (sosShowing) {
                    BackHandler { } // Only the buttons on the SOS screen can close it.
                    SosScreen(sos, config, onRetry = app.sos::retry, onClose = app.sos::close)
                    return@Surface
                }
                // There is nothing behind a home screen, so Back never leaves it.
                BackHandler { if (screen is Screen.Resize) editPage() else home() }
                Box(Modifier.safeDrawingPadding()) {
                    when (screen) {
                        Screen.Home, Screen.Arrange, is Screen.Resize -> HomeScreen(
                            config = config,
                            apps = apps,
                            battery = battery,
                            needsSetup = !setUp,
                            resizing = (screen as? Screen.Resize)?.itemId,
                            arranging = screen == Screen.Arrange,
                            homePresses = nav.homePresses,
                            onPerson = { nav.screen = Screen.Call(it) },
                            onApp = app.apps::launch,
                            onLink = { openWebPage(this@MainActivity, it.url) },
                            onAllApps = { nav.screen = Screen.AllApps },
                            onControls = { nav.screen = Screen.Controls },
                            onSettings = { openSettings() },
                            onResize = { nav.screen = Screen.Resize(it.id) },
                            onResized = { item -> store.update { it.with(item) } },
                            onMove = { item, to -> store.update { it.withMoved(item.id, to.id) } },
                            onResizeDone = editPage,
                            onSave = home,
                            onEditItem = {
                                nav.focus = it.id
                                nav.before = null
                                nav.screen = Screen.Settings(Page.Edit(it))
                            },
                            onAdd = {
                                nav.focus = null
                                nav.before = config.items.map { it.id }.toSet()
                                nav.screen = Screen.Settings(Page.AddMenu)
                            },
                            focus = nav.focus ?: nav.before?.let { before -> config.items.find { it.id !in before }?.id },
                            onSos = app.sos::start,
                            onHelper = ::toggleHelper,
                        )
                        Screen.AllApps -> AllAppsScreen(
                            apps = apps.filter { it.packageName !in config.hiddenPackages },
                            iconScale = config.iconScale,
                            onApp = { home(); app.apps.launch(it) },
                            onBack = home,
                        )
                        Screen.Controls -> ControlsScreen(config.lowestVolume, config.lowestBrightness, onBack = home)
                        is Screen.Call -> CallScreen(
                            person = screen.person,
                            onCall = { home(); contact(screen.person) },
                            onCancel = home,
                        )
                        is Screen.Settings -> SettingsScreen(
                            config = config,
                            apps = apps,
                            start = screen.start,
                            onAddWidget = ::addWidget,
                            onResize = { nav.screen = Screen.Resize(it.id) },
                            onArrange = { nav.screen = Screen.Arrange },
                            onTryHelper = { home(); toggleHelper() },
                            onBack = home,
                        )
                    }
                }
            }
        }
    }

    private companion object {
        const val CLOSE_SETTINGS_MS = 120_000L
        const val CONFIGURE_WIDGET = 1001
    }
}
