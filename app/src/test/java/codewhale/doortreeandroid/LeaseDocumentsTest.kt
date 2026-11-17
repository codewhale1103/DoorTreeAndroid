package codewhale.doortreeandroid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaseDocumentsTest {
    private fun request(id: String, status: String, session: String = id) =
        LeaseSigningRequestItem(id, session, "tenant-0", "Property", status, "en", if (status == "complete") 2 else 1, 2)

    @Test fun signatureSectionContainsOnlyRequestsStillAwaitingThisTenantsSignature() {
        val items = listOf(request("needs-me", "pending"), request("waiting-for-others", "signed"), request("finished", "complete"), request("cancelled", "cancelled"))
        assertEquals(listOf("needs-me"), pendingLeaseSigningRequests(items).map { it.id })
        assertEquals(listOf("finished"), completedLeaseSigningRequests(items).map { it.id })
    }

    @Test fun signingRemovesTheRequestUntilTheFinalDocumentIsReady() {
        val item = request("lease", "pending")
        assertEquals(1, pendingLeaseSigningRequests(listOf(item)).size)
        val signed = item.copy(status = "signed")
        assertTrue(pendingLeaseSigningRequests(listOf(signed)).isEmpty())
        assertTrue(completedLeaseSigningRequests(listOf(signed)).isEmpty())
        val complete = item.copy(status = "complete")
        assertTrue(pendingLeaseSigningRequests(listOf(complete)).isEmpty())
        assertEquals(1, completedLeaseSigningRequests(listOf(complete)).size)
    }

    @Test fun completedDocumentsAreUniquePerLeaseEvenWithMoreThanOneLinkedSigner() {
        val items = listOf(request("one", "complete", "same"), request("two", "complete", "same"), request("other", "complete"))
        assertEquals(listOf("same", "other"), completedLeaseSigningRequests(items).map { it.sessionId })
    }
}
