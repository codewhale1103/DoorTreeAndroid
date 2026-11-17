package codewhale.doortreeandroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NotificationTrayTest {
    private fun notice(id: String, read: Boolean, day: String?, sentAt: String = "") = NoticeItem(
        id = id, title = "Notice $id", date = day.orEmpty(), fileName = "notice.pdf", language = "en",
        noticePath = "", propertyId = "property", propertyName = "Property", read = read,
        recipientName = "Tenant", sentAt = sentAt, status = "", storagePath = "", tenantDirectoryId = "tenant",
        tenantUid = "tenant", unitId = "unit", unitNumber = "1", url = "https://example.test/notice.pdf",
        databasePath = "notices/$id", sortDate = day?.let(LocalDate::parse)
    )

    @Test fun unreadNoticesComeBeforeReadHistoryAndEachGroupIsNewestFirst() {
        val notices = listOf(notice("read-new", true, "2026-11-13"), notice("unread-old", false, "2026-11-10"), notice("unread-new", false, "2026-11-12"), notice("read-old", true, "2026-11-01"))
        assertEquals(listOf("unread-new", "unread-old", "read-new", "read-old"), notificationTrayNotices(notices, false).map { it.id })
    }

    @Test fun unreadFilterExcludesHistoryWithoutChangingReadState() {
        val notices = listOf(notice("read", true, "2026-11-13"), notice("unread", false, "2026-11-10"))
        assertEquals(listOf("unread"), notificationTrayNotices(notices, true).map { it.id })
        assertTrue(notices.first().read)
        assertEquals(2, notificationTrayNotices(notices, false).size)
    }

    @Test fun sameDayNoticesUseTheirDeliveryTimeAndMissingDatesRemainLast() {
        val notices = listOf(notice("missing", false, null), notice("morning", false, "2026-11-13", "2026-11-13T08:00:00Z"), notice("evening", false, "2026-11-13", "2026-11-13T20:00:00Z"))
        assertEquals(listOf("evening", "morning", "missing"), notificationTrayNotices(notices, false).map { it.id })
    }
}
