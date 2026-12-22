package com.oldlauncher.app.ui

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.oldlauncher.app.Brightness
import com.oldlauncher.app.Config
import com.oldlauncher.app.Controls
import com.oldlauncher.app.Method
import com.oldlauncher.app.R
import com.oldlauncher.app.WhatsAppHelper
import com.oldlauncher.app.app
import com.oldlauncher.app.deviceName
import com.oldlauncher.app.has
import com.oldlauncher.app.helper.ScreenHelper

private class Need(val title: String, val why: String, val permissions: List<String>)

/** Only asks for what the chosen ways of getting in touch will use. */
private fun needs(config: Config): List<Need> = buildList {
    val methods = config.people.map { it.method } + listOfNotNull(config.sosMethod.takeIf { config.sosPerson != null })
    if (methods.any { it != Method.WHATSAPP_MESSAGE }) {
        add(Need("Calls", "Start calls from a photo or the SOS button", listOf(Manifest.permission.CALL_PHONE)))
    }
    if (methods.any { it.isWhatsAppCall } || config.helperOn) {
        add(
            Need(
                "Contacts",
                if (methods.any { it.isWhatsAppCall }) "Find people in WhatsApp, so it can call them"
                else "So the voice helper can find people's email addresses",
                listOf(Manifest.permission.READ_CONTACTS),
            ),
        )
    }
    if (config.helperOn) {
        add(Need("Microphone", "So the voice helper can hear", listOf(Manifest.permission.RECORD_AUDIO)))
    }
    if (Build.VERSION.SDK_INT >= 33) {
        add(
            Need(
                "Notifications", "Warn about low battery while another app is open",
                listOf(Manifest.permission.POST_NOTIFICATIONS),
            ),
        )
    }
}

/** Shows what is still missing for the launcher to work properly, with a button to fix each thing. */
@Composable
fun SetupChecklist(config: Config) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var checks by remember { mutableIntStateOf(0) }
    var asked by remember { mutableStateOf<Need?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val need = asked
        // Android stops showing the question after it's been refused, so send the carer to the app's own page.
        if (need != null && activity != null && !context.hasAll(need) && !activity.mayAskAgain(need)) {
            context.openSettings(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        }
        checks++
    }

    val homeRole = rememberHomeRole()
    // Reading the counter makes this run again after a permission changes.
    val missing = remember(checks, config) { needs(config).filterNot(context::hasAll) }

    val needsBrightness = remember(checks, config) {
        config.items.any { it is Controls } && !Brightness(context).allowed
    }

    val needsHelper = remember(checks, config) {
        val calls = config.people.any { it.method.isWhatsAppCall } ||
            (config.sosPerson != null && (config.sosAutoSend || config.sosMethod.isWhatsAppCall))
        calls && !WhatsAppHelper.isTurnedOn(context)
    }

    val needsScreenHelper = remember(checks, config) { (config.helperOn || config.bigNavBar) && !ScreenHelper.isTurnedOn(context) }
    // Android can lose its link to them when the tablet struggles to start up, and it doesn't try again by itself.
    val lostLink = remember(checks, config) {
        SystemClock.elapsedRealtime() > STARTED_MS && (ScreenHelper.isLost(context) || WhatsAppHelper.isTurnedOn(context) && !WhatsAppHelper.isRunning)
    }
    val needsKey = remember(checks, config) { config.helperOn && context.app.store.geminiKey.isBlank() }

    if (homeRole.held && missing.isEmpty() && !needsBrightness && !needsHelper && !needsScreenHelper && !lostLink && !needsKey &&
        config.sosPerson != null
    ) {
        SettingRow("Everything is set up", leading = { Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) })
        return
    }
    Heading("To finish setting up")
    missing.forEach { need ->
        Todo("Allow: ${need.title}", need.why) {
            asked = need
            permission.launch(need.permissions.toTypedArray())
        }
    }
    if (needsBrightness) {
        Todo("Allow: Brightness", "So the brightness buttons on the home page work") {
            context.openSettings(Brightness(context).askIntent())
        }
    }
    if (needsHelper) {
        Todo(
            "Allow: WhatsApp buttons",
            "So photos can start WhatsApp calls, and SOS can send its message. Turn on ${context.getString(R.string.whatsapp_helper)}",
        ) { context.openSettings(WhatsAppHelper.settingsIntent()) }
        RestrictedNote()
    }
    if (needsScreenHelper) {
        Todo(
            "Allow: Screen helper",
            (if (config.helperOn) "So the voice helper can see the screen and point at buttons" else "For the big Back and Home buttons") +
                ". Turn on ${context.getString(R.string.screen_helper)}",
        ) { context.openSettings(WhatsAppHelper.settingsIntent()) }
        if (!needsHelper) RestrictedNote()
    }
    if (lostLink) {
        Todo(
            "Turn this ${context.deviceName} off and on again",
            "Android has stopped running the screen helper or WhatsApp helper, though they are switched on. If this is still here afterwards, " +
                "turn them off and on again in Android's accessibility settings",
        ) { context.openSettings(WhatsAppHelper.settingsIntent()) }
    }
    if (needsKey) Note("The voice helper needs a Gemini key: open Voice helper below.")
    if (config.sosPerson == null) {
        Note(
            if (config.people.isEmpty()) "Add a person to the home page, then choose them for the SOS button."
            else "Open SOS button below and choose who it contacts.",
        )
    }
    // Last, because Android jumps to the home screen as soon as this is done.
    if (!homeRole.held) Todo("Make this the home screen", "So the Home button comes back here", homeRole.ask)
}

/** Android starts the helpers a little after everything else, so they aren't missed until it has had time to. */
private const val STARTED_MS = 3 * 60_000L

/** Whether the Home button leads to this launcher, and a way to ask Android for that. */
class HomeRole(val held: Boolean, val ask: () -> Unit)

@Composable
fun rememberHomeRole(): HomeRole {
    val context = LocalContext.current
    var checks by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    val question = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { checks++ }
    val held = remember(checks) { context.isDefaultHome() }
    return HomeRole(held) {
        val roles = if (Build.VERSION.SDK_INT >= 29) context.getSystemService(RoleManager::class.java) else null
        if (Build.VERSION.SDK_INT >= 29 && roles?.isRoleAvailable(RoleManager.ROLE_HOME) == true) {
            question.launch(roles.createRequestRoleIntent(RoleManager.ROLE_HOME))
        } else {
            context.openSettings(Intent(Settings.ACTION_HOME_SETTINGS))
        }
    }
}

@Composable
private fun Todo(title: String, why: String, onFix: () -> Unit) = SettingRow(
    title, why,
    leading = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
) { TextButton(onFix) { Text("Fix", fontSize = 17.sp) } }

private fun Context.hasAll(need: Need) = need.permissions.all(::has)

private fun Activity.mayAskAgain(need: Need) =
    need.permissions.any { ActivityCompat.shouldShowRequestPermissionRationale(this, it) }

private fun Context.isDefaultHome(): Boolean {
    val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == packageName
}
