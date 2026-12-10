package com.oldlauncher.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Browser
import android.widget.Toast

const val CHROME = "com.android.chrome"

/** Opens the page in Chrome, or in the usual browser if Chrome isn't there. */
fun openWebPage(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Asks the browser to reuse one tab for the launcher's links instead of piling up new ones.
        .putExtra(Browser.EXTRA_APPLICATION_ID, context.packageName)
    for (browser in listOf(CHROME, null)) {
        try {
            context.startActivity(intent.setPackage(browser))
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next one.
        }
    }
    Toast.makeText(context, "There is no web browser on this ${context.deviceName}", Toast.LENGTH_LONG).show()
}
