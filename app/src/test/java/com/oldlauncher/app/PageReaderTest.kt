package com.oldlauncher.app

import com.oldlauncher.app.helper.Doer
import com.oldlauncher.app.helper.PageReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageReaderTest {
    private fun lines(html: String) = PageReader.read(html, "https://www.example.com/a/b").lines

    @Test fun aTimetableIsReadARowAtATime() {
        val rows = lines("<table>" + listOf("08:00" to "Heysham", "19:15" to "Larne").joinToString("") { (at, to) -> "<tr><td><span>Departs</span></td><td>$at</td><td>$to</td></tr>" } + "</table>")
        assertEquals(listOf("Departs | 08:00 | Heysham", "Departs | 19:15 | Larne"), rows.map { it.words })
    }

    @Test fun linksSayWhereTheyGo() {
        val page = lines("<p>See <a href='../contact'>how to reach us</a> for more.</p><a href='/x'><h3>Opening times</h3></a><a href='tel:01624650000'>Ring us</a>")
        assertEquals("See how to reach us for more.", page[0].words)
        assertEquals("https://www.example.com/contact", page[1].to)
        assertTrue(page.any { it.link && it.words == "Opening times" && it.to == "https://www.example.com/x" })
        assertTrue(page.any { it.words == "Ring us 01624650000" })
    }

    @Test fun whatIsNotSeenIsLeftOut() {
        val page = lines("<script>var a=1</script><div hidden>Secret</div><div style='display:none'>Gone</div><p>Hello<style>p{}</style></p><input type=hidden name=t><input type=password name=p><input type=search placeholder='Search here'>")
        assertEquals(listOf("Hello", "Search here"), page.map { it.words })
        assertTrue(page[1].box)
    }

    @Test fun whatIsMeantToBeReadComesFirst() {
        val page = lines("<nav><a href='/m'>Menu</a></nav><main><p>${"The clinic opens at nine. ".repeat(12)}</p></main><footer>Contact</footer>")
        assertTrue(page.first().words.startsWith("The clinic"))
        assertTrue(page.any { it.words == "Menu" })
    }

    @Test fun timesAndPricesSetOutInPartsArePutTogether() {
        assertEquals("07:00 Sunny", lines("<p><span>07</span><span>:</span><span>00</span> Sunny</p>")[0].words)
        assertEquals("£12.50", lines("<p><span>£</span><span>12</span><span>.</span><span>50</span></p>")[0].words)
        assertEquals("Friday", lines("<p><b>F</b>riday</p>")[0].words)
    }

    @Test fun theSameLineIsFoundAgainInTheBrowser() {
        val shown = listOf("Upcoming Sailings", "DEPARTURE | 08:00 | Douglas | ARRIVAL | 11:45 | Heysham | FERRY | Manxman | Scheduled", "DEPARTURE | 13:45 | Heysham | ARRIVAL | 17:30 | Douglas | FERRY | Manxman | Scheduled")
        assertEquals(1, PageReader.sameLine("Scheduled | Departure | 08:00 | Douglas | Arrival | 11:45 | Heysham | Ferry | Manxman | Scheduled", shown))
        assertEquals(-1, PageReader.sameLine("Aston Villa 20:15 Liverpool", shown))
    }

    @Test fun onlyTheChosenDayOfAListIsRead() {
        val page = PageReader.read("<body><select><option>Wednesday 23 December</option><option selected>Saturday 26 December</option></select><p>07:40</p></body>", "https://www.example.com/")
        assertEquals(listOf("Saturday 26 December", "07:40"), page.lines.map { it.words })
    }

    @Test fun theChristmasBusPageIsOnlyForTheDaysItIsAbout() {
        val north = "https://www.iombusandrail.im/plan-your-journey/timetabled-services/timetables-north/"
        val festive = "https://www.iombusandrail.im/plan-your-journey/timetabled-services/festive-buses/"
        fun on(month: Int, day: Int, vararg sites: String) = Doer.busPages(sites.toList(), java.time.LocalDate.of(2026, month, day))
        assertEquals(listOf(north), on(12, 23, festive, north))
        assertEquals(listOf(festive, north), on(12, 24, north))
        assertEquals(listOf("https://www.bbc.co.uk/news"), on(12, 24, "https://www.bbc.co.uk/news"))
    }

    @Test fun theAppWorksOutTheNextBusFromTheRow() {
        fun read(after: String, vararg row: String) = org.json.JSONObject().put("found", true).put("asks", "leaving").put("after", after).put("from", "Lord Street, Stand D").put("row", org.json.JSONArray(row.toList()))
        val one = read("19:16", "18:40", "1910", "19:40", "20:10", "21:10")
        // One of them left out a bus further on, and it can have no more than one before it is sure.
        assertEquals("There is one at 19:40 from Lord Street, Stand D. The one after that is at 20:10.", Doer.nextLeaving(one, read("19:16", "19:10", "19:40", "20:10")))
        assertEquals("There is one at 19:40 from Lord Street, Stand D.", Doer.nextLeaving(one, read("19:16", "19:40", "21:10")))
        assertEquals(null, Doer.nextLeaving(one, read("19:16", "20:10", "21:10")))
        assertEquals(null, Doer.nextLeaving(read("23:30", "21:10"), read("23:30", "21:10")))
    }

    @Test fun aTimetableIsOnlyCertainWhenTwoReadingsAgree() {
        fun read(found: Boolean, vararg times: String) = org.json.JSONObject().put("found", found).put("times", org.json.JSONArray(times.toList()))
        assertTrue(Doer.agree(read(true, "19:10"), read(true, "1910", "19:58")))
        // Leaving at the same time isn't enough if it also says when it gets there.
        assertFalse(Doer.agree(read(true, "19:10", "20:01"), read(true, "19:10", "19:58")))
        assertFalse(Doer.agree(read(true, "19:10").put("answer", "It leaves at 19:10 and gets there at 20:01."), read(true, "19:10")))
        assertFalse(Doer.agree(read(true, "19:10"), read(true, "19:40")))
        assertFalse(Doer.agree(read(true, "19:10"), read(false)))
        assertTrue(Doer.agree(read(false), read(false)))
        assertTrue(PageReader.isPdf("https://www.example.im/media/tt003oms.pdf?v=2"))
        assertFalse(PageReader.isPdf("https://www.example.im/pdf/"))
    }
}
