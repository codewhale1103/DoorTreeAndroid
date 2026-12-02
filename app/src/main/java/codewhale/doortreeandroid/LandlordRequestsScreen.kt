package codewhale.doortreeandroid

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class RequestPage(val rows: List<LandlordRequest>, val cursor: String?, val hasMore: Boolean)
private fun JSONObject.requestMap(): Map<String, Any?> = keys().asSequence().associateWith { key ->
    fun native(value: Any?): Any? = when (value) {
        JSONObject.NULL -> null
        is JSONObject -> value.requestMap()
        is JSONArray -> (0 until value.length()).map { native(value.opt(it)) }
        else -> value
    }
    native(opt(key))
}
private suspend fun fetchRequestPage(parameters: JSONObject): RequestPage {
    val user = FirebaseAuth.getInstance().currentUser ?: error("Sign in to view requests.")
    val token = user.getIdToken(false).await().token ?: error("Could not verify your sign-in.")
    return withContext(Dispatchers.IO) {
        val connection = URL("https://us-central1-doortree-44647.cloudfunctions.net/getLandlordRequestsPage").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.connectTimeout = 15000; connection.readTimeout = 30000; connection.doOutput = true
            connection.outputStream.use { it.write(JSONObject().put("data", parameters).toString().toByteArray()) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val response = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty().ifBlank { "{}" })
            val result = response.optJSONObject("result") ?: error(response.optJSONObject("error")?.optString("message") ?: "Could not load requests.")
            val rows = result.optJSONArray("records") ?: JSONArray()
            val records = (0 until rows.length()).map { index ->
                val row = rows.getJSONObject(index)
                LandlordRequest(id = row.getString("id"), title = row.optString("title"), description = "", tenant = row.optString("tenant"),
                    property = row.optString("property"), unit = row.optString("unit"), date = row.optString("date"), status = row.optString("status"),
                    priority = row.optString("priority"), type = row.optString("type"), sourcePath = row.optString("sourcePath"), propertyId = row.optString("propertyId"))
            }
            RequestPage(records, result.optString("nextCursor").takeIf { it.isNotBlank() && it != "null" }, result.optBoolean("hasMore"))
        } finally { connection.disconnect() }
    }
}

@Composable
fun LandlordRequestsScreen(kind: String, store: LandlordDataStore, propertyId: String = "", propertyName: String = "") {
    var search by remember(kind, propertyId) { mutableStateOf("") }
    var includeCompleted by remember(kind, propertyId) { mutableStateOf(false) }
    var pages by remember(kind, propertyId) { mutableStateOf<List<RequestPage>>(emptyList()) }
    var index by remember(kind, propertyId) { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var detailError by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf<PropertyRequest?>(null) }
    var selectionProperty by remember { mutableStateOf("") }
    var opening by remember { mutableStateOf(false) }
    var generation by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val uid = FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
    suspend fun load(reset: Boolean = false) {
        if (loading && !reset) return
        if (reset) { generation++; pages = emptyList(); index = 0 }
        val version = generation
        loading = true; error = null
        try {
            val parameters = JSONObject().put("kind", kind).put("includeCompleted", includeCompleted)
                .put("propertyId", propertyId).put("propertyName", propertyName).put("search", search)
            pages.lastOrNull()?.cursor?.let { parameters.put("cursor", it) }
            val page = fetchRequestPage(parameters)
            if (version == generation && uid == FirebaseAuth.getInstance().currentUser?.uid) {
                if (page.rows.isEmpty() && !page.hasMore && pages.isNotEmpty()) pages = pages.dropLast(1) + pages.last().copy(hasMore = false)
                else { pages = pages + page; index = pages.lastIndex }
            }
        } catch (exception: Exception) {
            if (exception is kotlinx.coroutines.CancellationException) throw exception
            if (version == generation) error = exception.localizedMessage ?: "Could not load requests."
        } finally { if (version == generation) loading = false }
    }
    LaunchedEffect(kind, propertyId, includeCompleted, search) {
        generation++; val version = generation
        pages = emptyList(); index = 0; loading = true; error = null
        delay(250)
        if (generation == version) load(true)
    }
    RefreshableScreen(onRefresh = { load(true) }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
            item { OutlinedTextField(search, { search = it }, label = { Text(L("landlord.search_requests")) }, singleLine = true, modifier = Modifier.fillMaxWidth()) }
            item { FilterChip(includeCompleted, onClick = { includeCompleted = !includeCompleted }, label = { Text(L("landlord.include_completed")) }) }
            if (loading || opening) item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            error?.let { message -> item {
                Column { Text(message, color = DoorTreeTheme.destructive); TextButton(onClick = { scope.launch { load() } }) { Text(L("landlord.retry")) } }
            } }
            detailError?.let { message -> item { Text(message, color = DoorTreeTheme.destructive) } }
            val page = pages.getOrNull(index)
            if (page?.rows.isNullOrEmpty() && !loading && error == null) item { Text(L("landlord.no_requests"), color = DoorTreeTheme.textSecondary) }
            items(page?.rows.orEmpty(), key = { it.sourcePath }) { row ->
                TextButton(enabled = !opening, onClick = {
                    scope.launch {
                        if (!row.sourcePath.startsWith("users/$uid/")) return@launch
                        opening = true; detailError = null
                        try {
                            val value = FirebaseDatabase.getInstance(FirebaseConfig.databaseUrl).reference.child(row.sourcePath).get().await().value as? Map<*, *>
                                ?: error("This request is no longer available. Refresh the list.")
                            val data = value.entries.associate { it.key.toString() to it.value }
                            selectionProperty = LandlordRecordSupport.text(data["propertyId"]).ifBlank { row.propertyId.ifBlank { store.properties.firstOrNull { it.name.equals(row.property, true) }?.id ?: propertyId } }
                            selection = PropertyRequest(row.id, row.sourcePath, data)
                        } catch (exception: Exception) { detailError = exception.localizedMessage }
                        finally { opening = false }
                    }
                }, modifier = Modifier.fillMaxWidth().glassCard(cornerRadius = 16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(row.title, fontWeight = FontWeight.SemiBold, color = DoorTreeTheme.textPrimary)
                        Text(listOf(row.tenant,row.property,if(row.unit.isBlank()) "" else "Unit ${row.unit}").filter(String::isNotBlank).joinToString(" · "), color = DoorTreeTheme.textSecondary)
                        Text(listOf(row.date.take(10),row.status,row.priority).filter(String::isNotBlank).joinToString(" · "), color = DoorTreeTheme.textSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = index > 0 && !loading, onClick = { index--; error = null }) { Text(L("landlord.previous")) }
                    Text(LF("landlord.page", index + 1), color = DoorTreeTheme.textSecondary, modifier = Modifier.padding(top = 14.dp))
                    TextButton(enabled = page?.hasMore == true && !loading, onClick = {
                        if (index + 1 < pages.size) index++ else scope.launch { load() }
                    }) { Text(L("landlord.next")) }
                }
            }
        }
    }
    selection?.let { selected ->
        if (kind == "maintenance") PropertyMaintenanceDialog(uid, selectionProperty, selected, LandlordRecordSupport.records(store.propertyRecords[selectionProperty]?.get("concierge")), onDismiss = { selection = null }, onChanged = { scope.launch { load(true) } })
        else AlertDialog(onDismissRequest = { selection = null }, title = { Text(LandlordRecordSupport.text(selected.data["title"])) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (key in listOf("tenant","property","unit","status","priority","description")) {
                    val text = LandlordRecordSupport.text(selected.data[key]); if (text.isNotBlank()) Text(text)
                }
            } }, confirmButton = { TextButton(onClick = { selection = null }) { Text(L("landlord.close")) } })
    }
}
