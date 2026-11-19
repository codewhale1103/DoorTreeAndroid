package codewhale.doortreeandroid

import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import kotlinx.coroutines.CancellationException

/** A directory authUserId does not prove that a tenant app profile exists or belongs to this owner. */
internal object TenantProfileAppAccess {
    suspend fun linkedUid(
        landlordUid: String,
        candidateUid: String,
        readLandlordUid: suspend (String) -> String?
    ): String? {
        val owner = landlordUid.trim()
        val candidate = candidateUid.trim()
        if (owner.isBlank() || candidate.isBlank() || owner == candidate) return null
        return try {
            candidate.takeIf { readLandlordUid(candidate) == owner }
        } catch (exception: Exception) {
            if (exception is CancellationException) throw exception
            // Query.get() forwards the server's denial as a plain Exception; listener
            // APIs use DatabaseException. Accept only these specific denial messages.
            val message = exception.message?.trim()
            val serverDenied = message.equals("Permission denied", ignoreCase = true) ||
                message.equals("permission_denied", ignoreCase = true)
            val databaseDenied = exception is DatabaseException &&
                (message == DatabaseError.fromCode(DatabaseError.PERMISSION_DENIED).toException().message ||
                    message == "Firebase Database error: Permission denied")
            if (serverDenied || databaseDenied) null else throw exception
        }
    }
}
