package com.oldlauncher.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.PhoneLookup
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

fun Context.has(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** Getting in touch with people, by phone or through the WhatsApp app. */
object Reach {
    const val WHATSAPP = "com.whatsapp"
    private const val VOICE_ROW = "vnd.android.cursor.item/vnd.com.whatsapp.voip.call"
    private const val VIDEO_ROW = "vnd.android.cursor.item/vnd.com.whatsapp.video.call"

    /** False on most tablets. */
    fun canPhone(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    private fun hasWhatsApp(context: Context) =
        context.packageManager.getLaunchIntentForPackage(WHATSAPP) != null

    /** Starts the call, or opens the chat with [message] typed in. Returns false if that isn't possible. */
    suspend fun start(context: Context, person: Person, method: Method, message: String = ""): Boolean =
        when (method) {
            Method.PHONE -> phone(context, person.number)
            Method.WHATSAPP_CALL -> whatsAppCall(context, person, VOICE_ROW)
            Method.WHATSAPP_VIDEO -> whatsAppCall(context, person, VIDEO_ROW)
            Method.WHATSAPP_MESSAGE -> whatsAppMessage(context, person.number, message)
        }

    /** Says in plain words what would stop this from working, or null if it looks ready. */
    suspend fun problem(context: Context, number: String, method: Method): String? = when {
        method == Method.PHONE ->
            if (canPhone(context)) null
            else "This ${context.deviceName} can't make phone calls. Choose WhatsApp instead."
        !hasWhatsApp(context) -> "WhatsApp isn't installed on this ${context.deviceName} yet."
        internationalDigits(context, number) == null ->
            "WhatsApp needs the full number with its country code, such as +44 7700 900123."
        !method.isWhatsAppCall -> null
        // It can press the call button in the chat, so nothing else is needed.
        WhatsAppHelper.isTurnedOn(context) -> null
        !context.has(Manifest.permission.READ_CONTACTS) || !context.has(Manifest.permission.CALL_PHONE) ->
            "Allow Contacts and Calls on the Carer settings page first."
        callRow(context, number, if (method == Method.WHATSAPP_VIDEO) VIDEO_ROW else VOICE_ROW) == null ->
            "WhatsApp can't call this number from here yet, so the chat opens instead. If WhatsApp is linked to a " +
                "phone, allow WhatsApp buttons on the Carer settings page. Otherwise, save the number in this " +
                "${context.deviceName}'s contacts, then open WhatsApp, start a new chat and refresh the list."
        else -> null
    }

    private fun phone(context: Context, number: String): Boolean {
        if (!canPhone(context)) return false
        val uri = Uri.fromParts("tel", number, null)
        val telecom = context.getSystemService(TelecomManager::class.java)
        if (telecom != null && context.has(Manifest.permission.CALL_PHONE)) {
            try {
                telecom.placeCall(uri, Bundle())
                return true
            } catch (e: SecurityException) {
                Log.w("Reach", "Direct call refused, opening the dialler", e)
            }
        }
        return open(context, Intent(Intent.ACTION_DIAL, uri))
    }

    /**
     * Opens the chat with [message] typed and ready. WhatsApp doesn't let other apps press send, which
     * [WhatsAppHelper] does instead where it is turned on. Any screen WhatsApp was left on is closed first, so the
     * chat with someone else can't show while this one opens.
     */
    private fun whatsAppMessage(context: Context, number: String, message: String): Boolean {
        val digits = internationalDigits(context, number) ?: return false
        val uri = Uri.parse("https://wa.me/$digits").buildUpon()
            .apply { if (message.isNotEmpty()) appendQueryParameter("text", message) }
            .build()
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(WHATSAPP).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return open(context, intent)
    }

    /** Who [WhatsAppHelper] should see at the top of [person]'s chat before it presses anything. */
    suspend fun whatsAppChat(context: Context, person: Person): WhatsAppHelper.Chat? {
        val digits = internationalDigits(context, person.number) ?: return null
        return WhatsAppHelper.Chat(digits, contactNames(context, person.number) + person.name, person.name)
    }

    /** The names this number is saved under in the device's contacts, which WhatsApp shows them by. */
    private suspend fun contactNames(context: Context, number: String): List<String> = withContext(Dispatchers.IO) {
        if (!context.has(Manifest.permission.READ_CONTACTS)) return@withContext emptyList()
        val lookup = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        runCatching {
            context.contentResolver.query(lookup, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)?.use {
                buildList { while (it.moveToNext()) it.getString(0)?.let(::add) }
            }
        }.getOrNull().orEmpty()
    }

    /**
     * WhatsApp adds "Voice call" and "Video call" entries to people in the device's contacts.
     * Opening one, as the Contacts app does, starts the call. When WhatsApp is linked to a phone it adds none, so
     * [WhatsAppHelper] opens the chat and presses the call button there instead.
     */
    private suspend fun whatsAppCall(context: Context, person: Person, type: String): Boolean {
        val number = person.number
        val row = callRow(context, number, type)
        if (row != null) {
            val uri = ContentUris.withAppendedId(Data.CONTENT_URI, row)
            return open(context, Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).setPackage(WHATSAPP))
        }
        val button = if (type == VIDEO_ROW) WhatsAppHelper.Button.VIDEO_CALL else WhatsAppHelper.Button.VOICE_CALL
        val chat = whatsAppChat(context, person) ?: return false
        return WhatsAppHelper.openAndPress(button, chat) { whatsAppMessage(context, number, "") }
    }

    private suspend fun callRow(context: Context, number: String, type: String): Long? = withContext(Dispatchers.IO) {
        if (!context.has(Manifest.permission.READ_CONTACTS)) return@withContext null
        val digits = internationalDigits(context, number)
        if (digits != null) {
            firstId(
                context, Data.CONTENT_URI, Data._ID,
                "${Data.MIMETYPE} = ? AND ${Data.DATA1} = ?", arrayOf(type, "$digits@s.whatsapp.net"),
            )?.let { return@withContext it }
        }
        // In case WhatsApp files it differently, look through the entries of whoever has this number.
        val lookup = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        val contact = firstId(context, lookup, PhoneLookup.CONTACT_ID, null, null) ?: return@withContext null
        firstId(
            context, Data.CONTENT_URI, Data._ID,
            "${Data.MIMETYPE} = ? AND ${Data.CONTACT_ID} = ?", arrayOf(type, "$contact"),
        )
    }

    private fun firstId(context: Context, uri: Uri, column: String, where: String?, args: Array<String>?): Long? =
        runCatching {
            context.contentResolver.query(uri, arrayOf(column), where, args, null)
                ?.use { if (it.moveToFirst()) it.getLong(0) else null }
        }.onFailure { Log.w("Reach", "Could not read contacts", it) }.getOrNull()

    /** The number as WhatsApp wants it: country code first, digits only. */
    private fun internationalDigits(context: Context, number: String): String? {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val country = telephony?.networkCountryIso?.takeIf { it.isNotEmpty() } ?: Locale.getDefault().country
        val full = if (number.startsWith("00")) "+" + number.drop(2) else number
        val e164 = PhoneNumberUtils.formatNumberToE164(full, country.uppercase(Locale.ROOT))
            ?: full.takeIf { it.startsWith("+") && it.length >= 9 }
        return e164?.filter { it.isDigit() }
    }

    private fun open(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        Log.w("Reach", "Nothing can open that", e)
        false
    } catch (e: SecurityException) {
        Log.w("Reach", "Not allowed to open that", e)
        false
    }
}
