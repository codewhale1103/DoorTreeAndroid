package codewhale.doortreeandroid

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TenantRequestPagerTest {
    private fun row(id: String, day: String = "2026/November/4", createdAt: String = id) = RequestPageRow(id, day, buildJsonObject { put("createdAt", createdAt) })
    private class Fixture(val records: MutableList<RequestPageRow>) {
        val bodies = mutableListOf<List<String>>()
        val limits = mutableListOf<Int>()
        val metadataReads = mutableListOf<String>()
        var fail = false
        fun pager() = TenantRequestPager(
            readKeys = { suffix -> metadataReads += suffix; when (suffix) {
                "" -> records.map { it.day.substringBefore('/') }.distinct()
                else -> if (suffix.count { it == '/' } == 2) records.filter { it.day == suffix }.map { it.id }
                    else records.map { it.day }.filter { it.startsWith("$suffix/") }.map { it.removePrefix("$suffix/").substringBefore('/') }.distinct()
            } },
            readDay = { day, limit, before ->
                if (fail) { fail = false; error("network") }
                limits += limit
                val entries = records.filter { it.day == day }.sortedWith(compareByDescending<RequestPageRow> { it.values["createdAt"]!!.jsonPrimitive.content }.thenByDescending { it.id })
                    .filter { before == null || it.values["createdAt"]!!.jsonPrimitive.content < before.value.toString() || (it.values["createdAt"]!!.jsonPrimitive.content == before.value.toString() && it.id < before.key) }.take(limit)
                bodies += entries.map { it.id }
                entries
            }
        )
    }
    @Test fun loadsFourOnlyOnEachExplicitCallWithExclusiveTieCursor() = runBlocking {
        val fixture = Fixture((1..10).map { row("%02d".format(it), createdAt = "same-time") }.toMutableList())
        val pager = fixture.pager()
        assertTrue(fixture.bodies.isEmpty())
        assertEquals(listOf("10", "09", "08", "07"), pager.nextPage().map { it.id })
        assertEquals(4, fixture.bodies.flatten().size)
        assertEquals(listOf("06", "05", "04", "03"), pager.nextPage().map { it.id })
        assertEquals(listOf("02", "01"), pager.nextPage().map { it.id })
        assertFalse(pager.hasMore)
        assertEquals(listOf(4, 4, 4), fixture.limits)
    }
    @Test fun crossesDateAndYearBoundariesWithoutLoadingExtraBodies() = runBlocking {
        val fixture = Fixture(mutableListOf(row("new", "2026/January/1"), row("old1", "2025/December/31"), row("old2", "2025/December/31"), row("old3", "2025/December/31"), row("old4", "2025/December/31")))
        val pager = fixture.pager()
        assertEquals(4, pager.nextPage().size)
        assertEquals(4, fixture.bodies.flatten().size)
        assertEquals(listOf(4, 3), fixture.limits)
        assertEquals(1, pager.nextPage().size)
        assertFalse(pager.hasMore)
    }
    @Test fun failedPageCanRetryWithoutSkippingRequests() = runBlocking {
        val fixture = Fixture((1..9).map { row("%02d".format(it)) }.toMutableList())
        val pager = fixture.pager()
        pager.nextPage()
        fixture.fail = true
        assertTrue(runCatching { pager.nextPage() }.isFailure)
        assertEquals(listOf("05", "04", "03", "02"), pager.nextPage().map { it.id })
    }
    @Test fun deletionsInAlreadyLoadedRowsDoNotSkipOlderRequests() = runBlocking {
        val fixture = Fixture((1..10).map { row("%02d".format(it)) }.toMutableList())
        val pager = fixture.pager()
        pager.nextPage()
        fixture.records.removeAll { it.id in listOf("10", "09", "08") }
        assertEquals(4, pager.nextPage().size)
        assertEquals(listOf("02", "01"), pager.nextPage().map { it.id })
        assertFalse(pager.hasMore)
    }
    @Test fun doesNotEvenDiscoverOlderYearMetadataUntilAnotherPageNeedsIt() = runBlocking {
        val fixture = Fixture(((1..4).map { row("new$it") } + row("old", "2025/December/31")).toMutableList())
        val pager = fixture.pager()
        assertEquals(4, pager.nextPage().size)
        assertFalse(fixture.metadataReads.any { it.startsWith("2025") })
        assertEquals(listOf("old"), pager.nextPage().map { it.id })
        assertFalse(pager.hasMore)
    }
    @Test fun numericAndNamedMonthsSortChronologicallyAndEmptyHistoryStops() = runBlocking {
        assertEquals("2026-02-03", TenantRequestPager.dateKey("2026/February/3"))
        assertEquals("2026-11-04", TenantRequestPager.dateKey("2026/11/4"))
        val pager = Fixture(mutableListOf()).pager()
        assertTrue(pager.nextPage().isEmpty())
        assertFalse(pager.hasMore)
    }
}
