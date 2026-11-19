package codewhale.doortreeandroid

import com.google.firebase.database.DatabaseError
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TenantProfileAppAccessTest {
    @Test fun directoryOnlyAndSelfReferencesDoNotReadAppProfiles() = runBlocking {
        for (candidate in listOf("", "  ", "owner")) {
            assertNull(TenantProfileAppAccess.linkedUid("owner", candidate) { error("Unexpected app read") })
        }
    }
    @Test fun usesTheAppUidAndVerifiesItsExistingOwner() = runBlocking {
        val uid = TenantProfileAppAccess.linkedUid("owner", " app-uid ") { candidate ->
            assertEquals("app-uid", candidate)
            "owner"
        }
        assertEquals("app-uid", uid)
    }
    @Test fun missingAndForeignProfilesNeverEnableAppReads() = runBlocking {
        for (owner in listOf(null, "other")) {
            assertNull(TenantProfileAppAccess.linkedUid("owner", "app-uid") { owner })
        }
    }
    @Test fun deniedInvitedProfilesFallBackToLandlordRecords() = runBlocking {
        assertNull(TenantProfileAppAccess.linkedUid("owner", "invited-uid") {
            throw DatabaseError.fromCode(DatabaseError.PERMISSION_DENIED).toException()
        })
    }
    @Test fun queryGetServerDenialsAlsoFallBackToLandlordRecords() = runBlocking {
        for (failure in listOf(Exception("Permission denied"), Exception("permission_denied"),
            DatabaseError.fromStatus("permission_denied", "Permission denied").toException())) {
            assertNull(TenantProfileAppAccess.linkedUid("owner", "invited-uid") { throw failure })
        }
    }
    @Test fun connectionAndAuthenticationErrorsRemainVisible() = runBlocking {
        for (failure in listOf(IOException("offline"), DatabaseError.fromCode(DatabaseError.EXPIRED_TOKEN).toException())) {
            try {
                TenantProfileAppAccess.linkedUid("owner", "app-uid") { throw failure }
                fail("Connection and authentication errors should propagate")
            } catch (exception: Exception) { assertSame(failure, exception) }
        }
    }
    @Test fun cancellationIsNeverTreatedAsAnUnlinkedProfile() = runBlocking {
        val cancelled = CancellationException("closed")
        try {
            TenantProfileAppAccess.linkedUid("owner", "app-uid") { throw cancelled }
            fail("Cancellation should propagate")
        } catch (exception: CancellationException) { assertSame(cancelled, exception) }
    }
}
