package codewhale.doortreeandroid

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.*

internal data class RequestPageRow(val id: String, val day: String, val values: JsonObject)
internal data class RequestBoundary(val value: Any?, val key: String)

internal class TenantRequestPager(
    private val readKeys: suspend (String) -> List<String>,
    private val readDay: suspend (String, Int, RequestBoundary?) -> List<RequestPageRow>
) {
    var hasMore = true
        private set
    private var days = emptyList<String>()
    private var remainingYears: List<String>? = null
    private var remainingMonths = emptyList<String>()
    private var dayIndex = 0
    private var boundary: RequestBoundary? = null
    private var seen = emptySet<String>()

    suspend fun nextPage(): List<RequestPageRow> {
        if (!hasMore) return emptyList()
        val years = (remainingYears ?: readKeys("").filter { it.toIntOrNull() != null }.sortedByDescending { it.toInt() }).toMutableList()
        val months = remainingMonths.toMutableList()
        val availableDays = days.toMutableList()
        var index = dayIndex
        var cursor = boundary
        var loaded = seen.toMutableSet()
        val result = mutableListOf<RequestPageRow>()
        while (result.size < PAGE_SIZE) {
            if (index >= availableDays.size) {
                if (months.isEmpty()) {
                    if (years.isEmpty()) break
                    val year = years.removeAt(0)
                    months += readKeys(year).map { "$year/$it" }.filter { dateKey("$it/1").isNotEmpty() }.sortedByDescending { dateKey("$it/1") }
                    continue
                }
                val month = months.removeAt(0)
                availableDays += readKeys(month).map { "$month/$it" }.filter { dateKey(it).isNotEmpty() }.sortedByDescending(::dateKey)
                continue
            }
            val day = availableDays[index]
            val ids = readKeys(day).toSet()
            val remaining = PAGE_SIZE - result.size
            val records = readDay(day, remaining, cursor)
            result += records
            loaded.addAll(records.map { it.id })
            records.lastOrNull()?.let { record ->
                val raw = record.values["createdAt"] as? JsonPrimitive
                val value = when {
                    raw == null || raw is JsonNull -> null
                    raw.isString -> raw.content
                    raw.booleanOrNull != null -> raw.booleanOrNull
                    else -> raw.doubleOrNull
                }
                cursor = RequestBoundary(value, record.id)
            }
            if (records.size < remaining || (ids - loaded).isEmpty()) { index++; cursor = null; loaded = mutableSetOf() }
        }
        // A failed page leaves the cursor intact for retry.
        dayIndex = index; boundary = cursor; seen = loaded
        days = availableDays; remainingYears = years; remainingMonths = months
        hasMore = index < availableDays.size || months.isNotEmpty() || years.isNotEmpty()
        return result
    }

    companion object {
        const val PAGE_SIZE = 4
        fun dateKey(path: String): String {
            val parts = path.split('/')
            if (parts.size != 3) return ""
            val year = parts[0].toIntOrNull() ?: return ""
            val month = parts[1].toIntOrNull() ?: (listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december").indexOf(parts[1].lowercase()) + 1)
            val day = parts[2].toIntOrNull() ?: return ""
            return if (month in 1..12 && day in 1..31) "%04d-%02d-%02d".format(java.util.Locale.ROOT, year, month, day) else ""
        }
        fun firebase(uid: String, restClient: FirebaseRestClient, token: suspend () -> String): TenantRequestPager {
            val root = "users/$uid/maintenance/requests"
            return TenantRequestPager(
                readKeys = { suffix -> restClient.fetchDatabaseKeys(if (suffix.isEmpty()) root else "$root/$suffix", token()) },
                readDay = { day, limit, before ->
                    var query = FirebaseDatabase.getInstance(FirebaseConfig.databaseUrl).getReference("$root/$day").orderByChild("createdAt")
                    if (before != null) query = when (val value = before.value) {
                        is String -> query.endBefore(value, before.key)
                        is Number -> query.endBefore(value.toDouble(), before.key)
                        is Boolean -> query.endBefore(value, before.key)
                        else -> query.endBefore(null as String?, before.key)
                    }
                    query.limitToLast(limit).get().await().children.toList().asReversed().mapNotNull { child ->
                        val id = child.key ?: return@mapNotNull null
                        val values = firebaseJson(child.value) as? JsonObject ?: return@mapNotNull null
                        RequestPageRow(id, day, values)
                    }
                }
            )
        }
        private fun firebaseJson(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is String -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            is Boolean -> JsonPrimitive(value)
            is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to firebaseJson(it.value) })
            is List<*> -> JsonArray(value.map(::firebaseJson))
            else -> JsonNull
        }
    }
}

@Composable
fun RequestPaginationControls(store: TenantDataStore) {
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        store.maintenanceRequestsError?.let { Text(it, color = DoorTreeTheme.destructive) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (store.canShowMoreMaintenanceRequests) TextButton(enabled = !store.isLoadingMaintenanceRequests, onClick = { scope.launch { store.showMoreMaintenanceRequests() } }) {
                if (store.isLoadingMaintenanceRequests) CircularProgressIndicator(Modifier.size(18.dp)) else Text(L("requests.show_more"))
            }
            if (store.visibleMaintenanceRequestCount > TenantRequestPager.PAGE_SIZE) TextButton(enabled = !store.isLoadingMaintenanceRequests, onClick = { store.showLessMaintenanceRequests() }) { Text(L("requests.show_less")) }
        }
    }
}
