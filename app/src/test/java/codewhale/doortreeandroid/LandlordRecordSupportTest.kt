package codewhale.doortreeandroid

import org.junit.Assert.*
import org.junit.Test

class LandlordRecordSupportTest {
    @Test fun activeTenantsRecognizeCanonicalAndNumericPropertyReferences() {
        assertTrue(LandlordRecordSupport.isActive(mapOf("propertyId" to "maralago")))
        assertTrue(LandlordRecordSupport.isActive(mapOf("property" to 0)))
        assertEquals("new", LandlordRecordSupport.propertyId(mapOf("propertyId" to "new", "property" to "old")))
        assertFalse(LandlordRecordSupport.isActive(mapOf("propertyId" to "maralago", "leaseEnded" to true)))
        assertFalse(LandlordRecordSupport.isActive(emptyMap()))
    }

    @Test fun unitAssignmentsReconcileAuthIdsWithoutDuplicatingDirectoryTenants() {
        val directory = mapOf("directory" to mapOf("firstName" to "Current", "authUserId" to "auth"))
        val unit = mapOf("unitNumber" to 1, "rentAmount" to 1200, "tenants" to mapOf("auth" to mapOf("firstName" to "Stale", "authUserId" to "auth")))
        val people = LandlordRecordSupport.tenants(directory, mapOf("property" to mapOf("propertyName" to "Maralago", "units" to listOf(unit))))
        assertEquals(setOf("directory"), people.keys)
        val person = people.getValue("directory")
        assertEquals("Current", person["firstName"])
        assertEquals("property", person["propertyId"])
        assertEquals("Maralago", person["propertyName"])
        assertEquals(1, person["unitNumber"])
        assertEquals(1200, person["rentAmount"])
        assertTrue(LandlordRecordSupport.isActive(person))
    }

    @Test fun historicalUnitCopiesDoNotReactivateEndedOrMoveReassignedTenants() {
        val directory = mapOf("ended" to mapOf("firstName" to "Ended", "leaseEnded" to true),
            "moved" to mapOf("firstName" to "Moved", "propertyId" to "new", "propertyName" to "New"))
        val tenants = mapOf("ended" to mapOf("firstName" to "Old", "directoryId" to "ended"),
            "moved" to mapOf("firstName" to "Old", "directoryId" to "moved"))
        val people = LandlordRecordSupport.tenants(directory, mapOf("old" to mapOf("propertyName" to "Old", "units" to mapOf("one" to mapOf("tenants" to tenants)))))
        assertFalse(LandlordRecordSupport.isActive(people.getValue("ended")))
        assertEquals("new", people["moved"]?.get("propertyId"))
        assertEquals("New", people["moved"]?.get("propertyName"))
    }

    @Test fun legacySingleAndArrayAssignmentsAreVisible() {
        val person = mapOf("firstName" to "Legacy", "directoryId" to "tenant")
        val unit = mapOf("number" to 0, "tenant" to person)
        val people = LandlordRecordSupport.tenants(null, mapOf("0" to mapOf("units" to listOf(unit))))
        assertEquals("0", people["tenant"]?.get("propertyId"))
        assertEquals(0, people["tenant"]?.get("unitNumber"))
        assertTrue(LandlordRecordSupport.isOccupied(unit))
        assertFalse(LandlordRecordSupport.isOccupied(mapOf("tenants" to listOf(person + ("leaseEnded" to true)))))
    }

    @Test fun participantResolvesBothDirectoryAndAuthIds() {
        val person = mapOf("authUserId" to "auth", "firstName" to "Tenant")
        val directory = mapOf("directory" to person)
        assertEquals(person, LandlordRecordSupport.participant("directory", directory))
        assertEquals(person, LandlordRecordSupport.participant("auth", directory))
        assertTrue(LandlordRecordSupport.participant("unknown", directory).isEmpty())
    }

    @Test fun closedStatusesAndDatesNormalizeLegacyValues() {
        listOf("resolved", "COMPLETED", " closed ", "cancelled", "canceled", "done").forEach { assertTrue(LandlordRecordSupport.isClosed(it)) }
        assertFalse(LandlordRecordSupport.isClosed("in progress"))
        assertEquals(LandlordRecordSupport.date(1_800_000_000L), LandlordRecordSupport.date(1_800_000_000_000L))
        assertEquals(1_800_000_000_000L, LandlordRecordSupport.millis(LandlordRecordSupport.date(1_800_000_000L)))
        assertEquals("2026-11-13", LandlordRecordSupport.date("", "2026-11-13"))
        assertEquals("123", LandlordRecordSupport.text(123))
    }

    @Test fun dateTreeRequestsIncludeArrayDaysAndStopBeforeNestedTimeline() {
        val request = mapOf("issue" to "Leak", "date" to "2026-11-13", "timeline" to mapOf("note" to mapOf("title" to "Changed", "status" to "new")))
        val tree = mapOf("2026" to mapOf("November" to listOf(null, mapOf("request" to request))))
        assertEquals(listOf("request"), LandlordRecordSupport.requestRecords(tree).map { it.first })
        assertEquals(listOf("flat"), LandlordRecordSupport.requestRecords(mapOf("flat" to request)).map { it.first })
    }

    @Test fun parsedTenantsKeepTalAssignmentsAndPropertyOccupancyIncludesLegacyPeople() {
        val tenants = parseLandlordTenants(mapOf("tal" to mapOf("firstName" to "Tal", "propertyId" to "property")))
        assertTrue(tenants.single().active)
        val property = parseLandlordProperties(mapOf("property" to mapOf("numberOfUnits" to 4,
            "units" to listOf(mapOf("tenant" to mapOf("firstName" to "Legacy")), mapOf("status" to "vacant"))))).single()
        assertEquals(4, property.unitCount)
        assertEquals(1, property.occupiedCount)
    }

    @Test fun conversationsRecoverNamesLocationPreviewAndTimestampFromMessages() {
        val directory = mapOf("directory" to mapOf("firstName" to "Claudio", "lastName" to "Test", "authUserId" to "auth", "propertyName" to "Maralago", "unitNumber" to 1))
        val conversation = parseLandlordConversations(mapOf("auth" to mapOf("messages" to mapOf(
            "one" to mapOf("text" to "First", "sentAt" to "", "timestamp" to 1_800_000_000_000L, "senderUserId" to "auth"),
            "two" to mapOf("text" to "Latest", "sentAt" to "2027-01-16T08:00:00Z", "senderUserId" to "owner", "read" to true)
        ))), "owner", directory).single()
        assertEquals("Claudio Test", conversation.name)
        assertEquals("Maralago", conversation.propertyName)
        assertEquals("1", conversation.unit)
        assertEquals("Latest", conversation.preview)
        assertEquals(1, conversation.unreadCount)
        assertTrue(conversation.updatedAt > 1_800_000_000_000L)
        assertTrue(conversation.messages.first().sentAt.startsWith("2027-01-15"))
    }

    @Test fun requestsDeduplicateNewestAndKeepMaintenanceIssueAndCompletedStatus() {
        val old = mapOf("issue" to "Leak", "createdAt" to "", "date" to "2026-11-01", "status" to "new")
        val recent = old + mapOf("createdAt" to "2026-11-13T10:00:00Z", "status" to "completed")
        val requests = parseLandlordRequests(mapOf("old" to mapOf("same" to old), "new" to mapOf("same" to recent)), true)
        assertEquals(1, requests.size)
        assertEquals("Leak", requests.single().title)
        assertEquals("maintenance", requests.single().type)
        assertTrue(requests.single().isClosed)
    }

    @Test fun recurringEventsUseOccurrenceAndFallbackToCalendarPath() {
        val events = parseLandlordEvents(mapOf("2026" to mapOf("11-13" to mapOf(
            "recurring" to mapOf("title" to "Recurring", "startDate" to "2026-01-01", "occurrenceDate" to "2026-11-13", "unit" to 1),
            "legacy" to mapOf("title" to "Legacy", "occurrenceDate" to "", "startDate" to "2026-11-14"),
            "missing" to mapOf("title" to "From path")
        ))))
        assertEquals("2026-11-13", events.first { it.title == "Recurring" }.startDate)
        assertEquals("1", events.first { it.title == "Recurring" }.unit)
        assertEquals("2026-11-14", events.first { it.title == "Legacy" }.startDate)
        assertEquals("2026-11-13", events.first { it.title == "From path" }.startDate)
    }

    @Test fun calendarOccurrencesRetainTheScheduledTimeAcrossDays() {
        val zone = java.time.ZoneId.systemDefault()
        val original = java.time.LocalDateTime.of(2026, 1, 10, 14, 30).atZone(zone).toInstant().toString()
        val occurrence = java.time.LocalDate.of(2026, 11, 13).atStartOfDay(zone).toInstant().toString()
        val combined = LandlordRecordSupport.eventDate(mapOf("startDate" to original, "occurrenceDate" to occurrence), "2026-11-13")
        val local = java.time.Instant.parse(combined).atZone(zone)
        assertEquals(java.time.LocalDate.of(2026, 11, 13), local.toLocalDate())
        assertEquals(java.time.LocalTime.of(14, 30), local.toLocalTime())
    }

    @Test fun completedMaintenancePathClosesRecordsWithoutStatus() {
        val completed = parseLandlordRequests(mapOf("old" to mapOf("issue" to "Repaired", "date" to "2026-11-13")), maintenance = true, completed = true)
        assertTrue(completed.single().isClosed)
    }

    @Test fun conversationMessagesSortChronologicallyWithinTheSameSecond() {
        val messages = mapOf("earlier" to mapOf("sentAt" to "2026-11-13T14:00:00Z"),
            "later" to mapOf("sentAt" to "2026-11-13T14:00:00.123Z"))
        val conversation = parseLandlordConversations(mapOf("person" to mapOf("messages" to messages)), "owner", emptyMap()).single()
        assertEquals(listOf("earlier", "later"), conversation.messages.map { it.id })
    }

    @Test fun legacyRentBalancesAndReceivedAtPaymentsRemainVisible() {
        val charges = parseLandlordRentCharges(mapOf("2026-11" to mapOf(
            "unpaid" to mapOf("amount" to 1000, "status" to "unpaid", "propertyId" to 0),
            "paid" to mapOf("amount" to 900, "status" to "paid", "paymentHistory" to mapOf("payment" to mapOf("amount" to 900,
                "receivedAt" to 1_800_000_000_000L, "date" to "", "paymentMethod" to "cash")))
        )))
        assertEquals(1000.0, charges.first { it.id == "unpaid" }.balance, 0.0)
        assertEquals("0", charges.first { it.id == "unpaid" }.propertyId)
        val paid = charges.first { it.id == "paid" }
        assertEquals(0.0, paid.balance, 0.0)
        assertEquals("cash", paid.paymentHistory.single().method)
        assertTrue(paid.paymentHistory.single().date.startsWith("2027-01-15"))
    }
}
