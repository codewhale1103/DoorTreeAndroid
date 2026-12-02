package codewhale.doortreeandroid

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

private fun pText(record: Map<String, Any?>, key: String): String = record[key]?.toString()?.trim().orEmpty()
private fun pRecords(value: Any?): List<Pair<String, Map<String, Any?>>> = when (value) {
    is Map<*, *> -> value.mapNotNull { (key, item) ->
        if (item is Map<*, *>) key.toString() to item.entries.associate { it.key.toString() to it.value } else null
    }
    is List<*> -> value.mapIndexedNotNull { index, item ->
        if (item is Map<*, *>) index.toString() to item.entries.associate { it.key.toString() to it.value } else null
    }
    else -> emptyList()
}

private fun occupantNames(value: Any?): List<String> = when (value) {
    is String -> listOf(value).filter(String::isNotBlank)
    is Map<*, *> -> {
        val record = value.entries.associate { it.key.toString() to it.value }
        if (record.containsKey("firstName") || record.containsKey("lastName") || record.containsKey("name")) {
            listOf(listOf(pText(record, "firstName"), pText(record, "lastName")).filter(String::isNotBlank).joinToString(" ").ifBlank { pText(record, "name") }).filter(String::isNotBlank)
        } else record.values.flatMap(::occupantNames)
    }
    is List<*> -> value.flatMap(::occupantNames)
    else -> emptyList()
}

internal data class PropertyRequest(val id: String, val path: String, val data: Map<String, Any?>) {
    val issue: String get() = pText(data, "issue").ifBlank { pText(data, "title") }
    val date: String get() = pText(data, "date").ifBlank { pText(data, "createdAt").take(10) }
}

private suspend fun sendConciergeJob(propertyId: String, requestId: String, requestDate: String, conciergeId: String): String = withContext(Dispatchers.IO) {
    val user = FirebaseAuth.getInstance().currentUser ?: error("Sign in again to send this request.")
    val idToken = user.getIdToken(false).await().token ?: error("Could not verify your sign-in.")
    val payload = JSONObject().put("data", JSONObject()
        .put("propertyId", propertyId)
        .put("requestId", requestId)
        .put("requestDate", requestDate)
        .put("conciergeId", conciergeId))
    val connection = URL("https://us-central1-doortree-44647.cloudfunctions.net/sendMaintenanceRequestToConciergeFromMobile")
        .openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.setRequestProperty("Authorization", "Bearer $idToken")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
        val response = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty().ifBlank { "{}" })
        if (response.has("error")) error(response.getJSONObject("error").optString("message", "Could not send this request."))
        response.optJSONObject("result")?.optString("jobId")?.takeIf(String::isNotBlank)
            ?: error("The server did not create an email job.")
    } finally { connection.disconnect() }
}

@Composable
fun LandlordPropertyWorkspaceScreen(propertyId: String, store: LandlordDataStore, onOpenTenant: (String) -> Unit) {
    val uid = FirebaseAuth.getInstance().currentUser?.uid
    val property = store.properties.firstOrNull { it.id == propertyId }
    val record = store.propertyRecords[propertyId].orEmpty()
    val name = property?.name ?: pText(record, "propertyName")
    var tab by remember(propertyId) { mutableStateOf("Units") }
    Column(Modifier.fillMaxSize()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
            items(listOf("Units", "Tenants", "Maintenance", "Renewals")) { choice ->
                FilterChip(tab == choice, onClick = { tab = choice }, label = { Text(choice) })
            }
        }
        if (tab == "Maintenance") {
            LandlordRequestsScreen("maintenance", store, propertyId, name)
        } else LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 28.dp)
        ) {
            item {
                Column(Modifier.fillMaxWidth().glassCard(cornerRadius = 17.dp).padding(16.dp)) {
                    Text(name, color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold, fontSize = 23.sp)
                    Text(property?.address.orEmpty(), color = DoorTreeTheme.textSecondary)
                }
            }
            when (tab) {
                "Units" -> {
                    val units = pRecords(record["units"]).sortedBy { it.first.toIntOrNull() ?: 0 }
                    if (units.isEmpty()) item { PropertyEmpty("No units yet") }
                    items(units, key = { it.first }) { (_, unit) ->
                        val number = pText(unit, "unitNumber")
                        val nested = occupantNames(unit["tenants"] ?: unit["tenant"])
                        val fallback = store.tenants.filter { tenant ->
                            val raw = store.tenantRecords[tenant.id].orEmpty()
                            (pText(raw, "property") == propertyId || tenant.propertyName.equals(name, true)) && tenant.unit == number && tenant.active
                        }.map { it.name }
                        val occupants = (nested.ifEmpty { fallback }).distinct().sorted()
                        val status = pText(unit, "status").ifBlank { if (occupants.isEmpty()) "Vacant" else "Occupied" }
                        val occupantText = if (occupants.isEmpty()) {
                            if (status.equals("occupied", true)) "Occupant details unavailable" else ""
                        } else "Occupied by ${occupants.joinToString(", ")}"
                        PropertyLine("Unit $number", listOf(status, occupantText).filter(String::isNotBlank).joinToString(" · "))
                    }
                }
                "Tenants" -> {
                    val tenants = store.tenants.filter { tenant ->
                        pText(store.tenantRecords[tenant.id].orEmpty(), "property") == propertyId || tenant.propertyName.equals(name, true)
                    }
                    if (tenants.isEmpty()) item { PropertyEmpty("No tenants for this property") }
                    items(tenants, key = { it.id }) { tenant ->
                        PropertyLine(tenant.name, if (tenant.unit.isBlank()) "" else "Unit ${tenant.unit}") { onOpenTenant(tenant.id) }
                    }
                }
                "Renewals" -> {
                    val renewals = pRecords(record["renewals"])
                    if (renewals.isEmpty()) item { PropertyEmpty("No renewals for this property") }
                    items(renewals, key = { it.first }) { (_, renewal) ->
                        PropertyLine(pText(renewal, "type").ifBlank { "Renewal" }, listOf(pText(renewal, "renewalDate"), pText(renewal, "frequency"), pText(renewal, "amount")).filter(String::isNotBlank).joinToString(" · "))
                    }
                }
            }
        }
    }

}

@Composable
private fun PropertyLine(title: String, subtitle: String, onClick: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().glassCard(cornerRadius = 16.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp)) {
        Text(title, color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.SemiBold)
        if (subtitle.isNotBlank()) Text(subtitle, color = DoorTreeTheme.textSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun PropertyEmpty(message: String) { Text(message, color = DoorTreeTheme.textSecondary, modifier = Modifier.padding(16.dp)) }

@Composable
internal fun PropertyMaintenanceDialog(uid: String, propertyId: String, request: PropertyRequest, concierge: List<Pair<String, Map<String, Any?>>>, onDismiss: () -> Unit, onChanged: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var tab by remember(request.path) { mutableStateOf("Overview") }
    var choosing by remember(request.path) { mutableStateOf(false) }
    var workerId by remember(request.path) { mutableStateOf(concierge.firstOrNull()?.first.orEmpty()) }
    var sending by remember(request.path) { mutableStateOf(false) }
    var message by remember(request.path) { mutableStateOf<String?>(null) }
    var saving by remember(request.path) { mutableStateOf(false) }
    var confirmingDelete by remember(request.path) { mutableStateOf(false) }
    fun mutate(action: String) {
        if (saving) return
        saving = true
        message = null
        scope.launch {
            try {
                mutateLandlordMaintenance(request.path, action)
                onChanged()
                onDismiss()
            } catch (exception: Exception) {
                message = exception.localizedMessage ?: L("landlord.maintenance.failed")
            } finally { saving = false }
        }
    }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(L("landlord.maintenance.delete")) },
            text = { Text(L("landlord.maintenance.delete_confirm")) },
            confirmButton = { TextButton(onClick = { confirmingDelete = false; mutate("delete") }) { Text(L("landlord.maintenance.delete"), color = DoorTreeTheme.destructive) } },
            dismissButton = { TextButton(onClick = { confirmingDelete = false }) { Text(L("landlord.maintenance.cancel")) } }
        )
    }
    val data = request.data

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (choosing) "Send to Concierge" else request.issue) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!choosing) {
                    if (!LandlordRecordSupport.isClosed(pText(data, "status"))) {
                        Button(enabled = !saving && !sending, onClick = { mutate("complete") }) { Text(L("landlord.maintenance.complete")) }
                    }
                    TextButton(enabled = !saving && !sending, onClick = { confirmingDelete = true }) { Text(L("landlord.maintenance.delete"), color = DoorTreeTheme.destructive) }
                    if (saving) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (choosing) {
                    Text("Email this request and completion link to an assigned concierge.", color = DoorTreeTheme.textSecondary)
                    concierge.forEach { (id, worker) ->
                        FilterChip(workerId == id, onClick = { workerId = id }, label = { Text(pText(worker, "label").ifBlank { id }) })
                    }
                    concierge.firstOrNull { it.first == workerId }?.second?.let { Text(pText(it, "email"), color = DoorTreeTheme.textSecondary) }
                } else {
                    Text(listOf(pText(data, "category"), pText(data, "property"), pText(data, "unit")).filter(String::isNotBlank).joinToString(" · "), color = DoorTreeTheme.textSecondary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("Overview", "Attachments", "Notes")) { choice -> FilterChip(tab == choice, onClick = { tab = choice }, label = { Text(choice) }) }
                    }
                    when (tab) {
                        "Overview" -> {
                            Text("Tenant: ${pText(data, "tenant")}")
                            Text("Assigned to: ${pText(data, "assign")}")
                            Text("Status: ${pText(data, "status")} · ${pText(data, "priority")}")
                            Text("Created: ${request.date}")
                            Text("Scheduled: ${pText(data, "preferredDate")}")
                            Text(pText(data, "description"))
                        }
                        "Attachments" -> {
                            val photos = (data["photos"] as? List<*>)?.mapNotNull { it as? String }
                                ?: (data["photos"] as? Map<*, *>)?.entries?.sortedBy { it.key.toString() }?.mapNotNull { it.value as? String }.orEmpty()
                            if (photos.isEmpty()) Text("No attachments yet")
                            photos.forEachIndexed { index, photo ->
                                TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(photo))) }) { Text("Open attachment ${index + 1}") }
                            }
                        }
                        else -> Text(pText(data, "internalNotes").ifBlank { "No internal notes" })
                    }
                }
                if (message != null) Text(message.orEmpty(), color = DoorTreeTheme.destructive)
                if (tab == "Overview" && !choosing) {
                    if (concierge.isEmpty()) Text("Assign a concierge worker on the web before sending.", color = DoorTreeTheme.textSecondary)
                    if ((!request.path.startsWith("users/") || request.path.contains("/properties/"))) Text("This older request has no matching maintenance record to send.", color = DoorTreeTheme.textSecondary)
                }
            }
        },
        confirmButton = {
            if (choosing || tab == "Overview") {
            TextButton(
                enabled = !saving && !sending && if (choosing) workerId.isNotBlank() else concierge.isNotEmpty() && request.path.startsWith("users/") && !request.path.contains("/properties/") && !LandlordRecordSupport.isClosed(pText(data, "status")),
                onClick = {
                    if (!choosing) { choosing = true; message = null }
                    else scope.launch {
                        sending = true
                        try {
                            val worker = concierge.firstOrNull { it.first == workerId }?.second ?: error("Choose a concierge")
                            val email = pText(worker, "email")
                            require(email.contains('@')) { "The selected concierge needs a valid email address." }
                            require(uid.isNotBlank()) { "Sign in again to send this request." }
                            val root = FirebaseDatabase.getInstance(FirebaseConfig.databaseUrl).reference
                            val jobId = sendConciergeJob(propertyId, request.id, request.date, workerId)
                            val queue = root.child("users/$uid/mailQueue/$jobId")
                            var result = "The concierge email is still pending. Check mail queue status."
                            for (attempt in 0 until 25) {
                                delay(1000)
                                val job = queue.get().await().value as? Map<*, *>
                                when (job?.get("status")?.toString()) {
                                    "sent" -> { result = "Sent to concierge"; break }
                                    "failed" -> error(job["error"]?.toString() ?: "The email could not be sent")
                                }
                            }
                            message = result
                            if (result == "Sent to concierge") choosing = false
                        } catch (exception: Exception) { message = exception.localizedMessage ?: "Could not send request" }
                        sending = false
                    }
                }
            ) { Text(if (choosing) { if (sending) "Sending…" else "Send" } else "Send to Concierge") }
            }
        },
        dismissButton = { TextButton(enabled = !saving, onClick = { if (choosing) choosing = false else onDismiss() }) { Text(if (choosing) "Back" else "Close") } }
    )
}

private suspend fun mutateLandlordMaintenance(sourcePath: String, action: String) {
    val user = FirebaseAuth.getInstance().currentUser ?: error("Sign in to manage maintenance requests.")
    val token = user.getIdToken(false).await().token ?: error("Could not verify your sign-in.")
    withContext(Dispatchers.IO) {
        val connection = URL("https://us-central1-doortree-44647.cloudfunctions.net/mutateLandlordMaintenanceRequest").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.doOutput = true
            val body = JSONObject().put("data", JSONObject().put("sourcePath", sourcePath).put("action", action))
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            val response = JSONObject(stream?.bufferedReader()?.use { it.readText() }.orEmpty().ifBlank { "{}" })
            check(response.optJSONObject("result")?.optBoolean("success") == true) {
                response.optJSONObject("error")?.optString("message") ?: "Could not update this request. Please try again."
            }
        } finally { connection.disconnect() }
    }
}
