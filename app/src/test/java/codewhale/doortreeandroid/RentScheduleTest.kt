package codewhale.doortreeandroid

import org.junit.Assert.*
import org.junit.Test
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

class RentScheduleTest {
    @Test fun endedLeaseHasNoGeneratedOrStoredSchedule() {
        val record = TenantRecord.fromSnapshot("tenant", Json.parseToJsonElement("""{"leaseEnded":true,"leaseStart":"2026-01-01","leaseEnd":"2027-01-01"}""").jsonObject)
        assertTrue(RentScheduleBuilder.entries(tenantRecord = record, leaseDetails = record.leaseDetails).isEmpty())
    }

    @Test fun cancelledEntriesAreExcludedForEveryLease() {
        for (status in listOf("void", "cancelled", "canceled", " VOID ")) {
            assertFalse(RentScheduleBuilder.includesLedgerEntry(status, "2026-12-01", false, ""))
        }
    }

    @Test fun endedLeaseRetainsArrearsButExcludesFutureCharges() {
        assertTrue(RentScheduleBuilder.includesLedgerEntry("pending", "2026-10-01", true, "2026-11-12"))
        assertTrue(RentScheduleBuilder.includesLedgerEntry("pending", "2026-11-12", true, "2026-11-12"))
        assertFalse(RentScheduleBuilder.includesLedgerEntry("pending", "2026-12-01", true, "2026-11-12"))
        assertTrue(RentScheduleBuilder.includesLedgerEntry("pending", "2026-12-01", false, "2026-11-12"))
    }

    @Test fun completedPaymentsRemainInHistory() {
        for (status in listOf("paid", "completed")) {
            assertTrue(RentScheduleBuilder.includesLedgerEntry(status, "2026-12-01", true, "2026-11-12"))
        }
    }
    @Test fun profileWithoutLeaseOrWithOnlyHistoricalDatesIsInactive() {
        for (body in listOf("{}", """{"landlordUID":"owner","leaseStart":"2026-01-01","leaseEnd":"2027-01-01"}""",
            """{"landlordUID":"owner","propertyId":"p1","unitNumber":"1","leaseStart":"2026-01-01","leaseEnded":true}""")) {
            val record = TenantRecord.fromSnapshot("tenant", Json.parseToJsonElement(body).jsonObject)
            assertFalse(record.hasActiveLease)
            assertTrue(RentScheduleBuilder.entries(tenantRecord = record, leaseDetails = record.leaseDetails).isEmpty())
        }
    }

    @Test fun assignedActiveLeaseIsRecognizedIncludingLegacyPropertyNames() {
        for (property in listOf(""""propertyId":"p1"""", """"propertyName":"Palm Springs"""")) {
            val body = """{"landlordUID":"owner",$property,"unitNumber":"1","leaseStart":"2026-01-01","leaseEnded":false}"""
            val record = TenantRecord.fromSnapshot("tenant", Json.parseToJsonElement(body).jsonObject)
            assertTrue(record.hasActiveLease)
            assertFalse(record.copy(leaseEnded = true).hasActiveLease)
            assertFalse(record.copy(landlordUID = "").hasActiveLease)
            assertFalse(record.copy(unitNumber = "").hasActiveLease)
        }
    }

    @Test fun parkingStopsOnlyWhenItsOwnContractEndsOrExpires() {
        val today = java.time.LocalDate.of(2026, 11, 12)
        assertFalse(RentScheduleBuilder.isParkingActive(true, "P1", "2099-01-01", today))
        assertFalse(RentScheduleBuilder.isParkingActive(false, "P1", "2026-11-12", today))
        assertFalse(RentScheduleBuilder.isParkingActive(false, "P1", "2026-11-11", today))
        assertFalse(RentScheduleBuilder.isParkingActive(false, "", "2099-01-01", today))
        assertTrue(RentScheduleBuilder.isParkingActive(false, "P1", "2026-11-13", today))
    }

    @Test fun activeParkingRetainsItsFutureScheduleAfterResidentialCancellation() {
        val record = TenantRecord.fromSnapshot("tenant", Json.parseToJsonElement("""{"landlordUID":"owner","leaseEnded":true,"leaseEarlyEndDate":"2026-11-12","parking":{"unit":"P1","endDate":"2099-01-01"}}""").jsonObject)
        assertFalse(record.hasActiveLease)
        assertTrue(record.hasActiveParking)
        assertTrue(RentScheduleBuilder.includesLedgerEntry("pending", "2027-01-01", !record.hasActiveParking, record.parkingEndDate))
        assertFalse(RentScheduleBuilder.includesLedgerEntry("void", "2027-01-01", !record.hasActiveParking, record.parkingEndDate))
    }

    @Test fun parkingStaysActiveAfterResidentialTerminationUntilParkingItselfEnds() {
        val active = TenantRecord.fromSnapshot("tenant", Json.parseToJsonElement("""{"landlordUID":"owner","parking":{"unit":"P1","endDate":"2099-01-01"}}""").jsonObject)
        assertFalse(active.hasActiveLease)
        assertTrue(active.hasActiveParking)
        assertTrue(active.copy(leaseEnded = true).hasActiveParking)
        assertFalse(active.copy(leaseEnded = true, parkingLeaseEnded = true).hasActiveParking)
        assertFalse(active.copy(parkingEndDate = "2000-01-01").hasActiveParking)
    }

}

