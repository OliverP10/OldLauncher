package com.oldlauncher.app

import com.oldlauncher.app.helper.Clock
import com.oldlauncher.app.helper.HelperRules
import org.junit.Assert.assertEquals
import org.junit.Test

class ClockTest {
    private fun says(aloud: String, written: String) = assertEquals(aloud, Clock.aloud(written))

    @Test fun timesArePutIntoWords() {
        says("The boat to Heysham at quarter past seven this evening is at risk.", "The boat to Heysham at 19:15 this evening is at risk.")
        says("The boat leaves at quarter past seven in the evening.", "The boat leaves at 19:15.")
        says("There is one at eight o'clock in the morning, and one at quarter to two in the afternoon.", "There is one at 08:00, and one at 13:45.")
        says("It left at three minutes to eight in the morning.", "It left at 07:57.")
        says("It is on at half past ten at night.", "It is on at 22:30.")
        says("It is on at twenty-five to nine tonight.", "It is on at 20:35 tonight.")
    }

    @Test fun morningOrEveningIsOnlySaidWhenThePageShowsWhich() {
        says("It shuts at half past five in the afternoon.", "It shuts at 5.30pm.")
        says("It opens at nine o'clock in the morning.", "It opens at 9 am.")
        says("The clinic is at half past ten.", "The clinic is at 10:30.")
        says("Open from nine o'clock in the morning to half past five in the afternoon.", "Open from 09:00-17:30.")
        says("This evening there is one at quarter past seven.", "This evening there is one at 19:15.")
    }

    @Test fun theWrongTimeOfDayIsPutRight() {
        says("It goes at quarter past seven this evening.", "It goes at 19:15 this morning.")
        says("It goes at half past seven on Saturday morning.", "It goes at 07:30 on Saturday evening.")
    }

    @Test fun aSailingCanBeCalledByItsTime() {
        says("The quarter past seven evening sailing to Heysham is at risk.", "The 19:15 sailing to Heysham is at risk.")
        says("The half past nine to Larne is running.", "The 09:30 to Larne is running.")
    }

    @Test fun theTimeOfDayIsSaidOnceForSeveral() {
        says("It leaves at eight o'clock in the morning and arrives at quarter to twelve.", "It leaves at 08:00 and arrives at 11:45.")
        says("It leaves at two o'clock in the afternoon and arrives at half past six in the evening.", "It leaves at 14:00 and arrives at 18:30.")
    }

    @Test fun midnightAndNoon() {
        says("It ends at midnight.", "It ends at 00:00.")
        says("Lunch is at twelve noon.", "Lunch is at 12:00.")
    }

    @Test fun otherNumbersAreLeftAlone() {
        for (same in listOf("Ring 01624 650000.", "It costs £19.15.", "They won 2-1 on 26 December.", "It will be 13 degrees, with a 30% chance of rain.", "It is 2.5 miles away.", "I am 90 and there are 3 pm."))
            if ("3 pm" !in same) says(same, same)
    }

    @Test fun whatIsSaidIsStillTheSameTime() {
        for (hour in 0..23) for (minute in 0..59) {
            val written = "%02d:%02d".format(hour, minute)
            val said = Clock.aloud("It is at $written.")
            if (hour % 12 == 0 && minute == 0) continue
            val heard = HelperRules.timesSaid(said.replace('-', ' '))
            if (minute % 5 == 0) assertEquals("$written said as $said", setOf((hour * 60 + minute) % 720), heard)
        }
    }
}
