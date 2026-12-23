package com.oldlauncher.app

import android.app.Activity
import android.content.ContentValues
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CalendarContract.Events
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.TimeZone

/**
 * Stands in for Google Calendar's page for a new event in practice jobs, as that wants a Google account and the emulator
 * has none. Laid out with the same words. It saves to the tablet's own calendar, for the job to be checked by.
 */
class PracticeCalendar : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val begin = intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, System.currentTimeMillis())
        val end = intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + 3_600_000)
        val allDay = intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false)
        val title = EditText(this).apply { hint = "Add title"; setText(intent.getStringExtra(Events.TITLE).orEmpty()) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(Button(context).apply { text = "Cancel"; setOnClickListener { finish() } })
            addView(Button(context).apply {
                text = "Save"
                isAllCaps = false
                setOnClickListener {
                    contentResolver.insert(Events.CONTENT_URI, ContentValues().apply {
                        put(Events.CALENDAR_ID, 1)
                        put(Events.TITLE, title.text.toString())
                        put(Events.DTSTART, begin)
                        put(Events.DTEND, end)
                        put(Events.ALL_DAY, if (allDay) 1 else 0)
                        put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
                    })
                    finish()
                }
            })
            addView(title)
            addView(TextView(context).apply { text = if (allDay) "All-day" else android.text.format.DateFormat.format("EEE, MMM d, yyyy h:mm a", begin); textSize = 20f })
        })
    }
}
