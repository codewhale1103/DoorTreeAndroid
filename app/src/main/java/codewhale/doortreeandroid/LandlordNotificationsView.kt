package codewhale.doortreeandroid

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import codewhale.doortreeandroid.ui.theme.DoorTreeTheme
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable
internal fun LandlordNotificationsView(notifications: LandlordNotificationStore, store: LandlordDataStore, initialKey: String = "", startSettings: Boolean = false, onBack: () -> Unit) {
    var unreadOnly by remember { mutableStateOf(false) }
    var propertyId by remember { mutableStateOf("") }
    var settings by remember { mutableStateOf(startSettings) }
    var destination by remember { mutableStateOf<JSONObject?>(null) }
    var request by remember { mutableStateOf<JSONObject?>(null) }
    var opening by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    fun back() { if (settings) settings = false else if (destination != null) destination = null else onBack() }
    BackHandler(onBack = ::back)
    suspend fun open(key: String) {
        if (opening) return
        opening = true
        try {
            val result = notifications.resolve(key)
            when (result.optString("route")) {
                "lease" -> uri.openUri(result.getString("url"))
                "maintenance", "request" -> request = result
                else -> destination = result
            }
        } catch (_: Exception) { notifications.error = L("landlord_notifications.unavailable") }
        finally { opening = false }
    }
    LaunchedEffect(initialKey) { if (initialKey.isNotBlank()) open(initialKey) }
    LaunchedEffect(unreadOnly, propertyId) { notifications.unreadOnly = unreadOnly; notifications.propertyId = propertyId; notifications.load(reset = true) }
    if (settings) {
        LandlordNotificationsMenuView(notifications, onBack = { settings = false })
        return
    }
    Column(Modifier.fillMaxSize().background(DoorTreeTheme.backgroundPrimary).topSafeAreaPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::back) { Icon(systemIcon("chevron.left"), L("notification_settings.back"), tint = DoorTreeTheme.textPrimary) }
            Text(L("notification_settings.title"), modifier = Modifier.weight(1f), fontSize = 22.sp, color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold)
            IconButton(onClick = { settings = true }) { Icon(systemIcon("gearshape"), L("landlord_notifications.settings"), tint = DoorTreeTheme.textPrimary) }
        }
        val resolved = destination
        if (resolved != null) {
            when (resolved.optString("route")) {
                "messages" -> LandlordConversationScreen(resolved.optString("participantId"), store)
                "tenant" -> TenantProfileScreen(resolved.optString("tenantId"), store.tenantRecords[resolved.optString("tenantId")], {}, false, initialEvents = true)
                "rent" -> LandlordRentDashboardScreen(store, focusChargeId = resolved.optString("recordId"), startOverdue = resolved.optBoolean("overdueOnly"))
            }
        } else LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!unreadOnly, onClick = { unreadOnly = false }, label = { Text(L("notifications.all")) })
                    FilterChip(unreadOnly, onClick = { unreadOnly = true }, label = { Text(L("notifications.unread")) })
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(propertyId.isBlank(), onClick = { propertyId = "" }, label = { Text(L("landlord_notifications.all_properties")) }) }
                    items(store.properties, key = { it.id }) { property -> FilterChip(propertyId == property.id, onClick = { propertyId = property.id }, label = { Text(property.name) }) }
                }
                if (notifications.unreadCount > 0) TextButton(onClick = { scope.launch { notifications.markAll() } }) { Text(L("landlord_notifications.mark_all")) }
            }
            notifications.error?.let { error -> item { Text(error, color = DoorTreeTheme.destructive) } }
            if (notifications.rows.none { !unreadOnly || !it.read } && !notifications.loading) item { Text(L("notifications.empty.message"), color = DoorTreeTheme.textSecondary) }
            items(notifications.rows.filter { !unreadOnly || !it.read }, key = { it.key }) { row ->
                Column(Modifier.fillMaxWidth().glassCard(cornerRadius = 18.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.fillMaxWidth().clickable(enabled = !opening) { scope.launch { open(row.key) } }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text((if (row.read) "" else "● ") + L("landlord_notifications.kind.${row.kind}"), fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
                        if (row.data["urgent"] == true) Text(L("landlord_notifications.urgent"), color = DoorTreeTheme.destructive)
                        Text(listOf(row.text("tenantName"), row.text("propertyName"), row.text("unit")).filter { it.isNotBlank() }.joinToString(" · "), color = DoorTreeTheme.textSecondary)
                        val count = (row.data["count"] as? Number)?.toInt() ?: 0
                        if (count > 0) Text(LF("landlord_notifications.summary_count", count), color = DoorTreeTheme.textPrimary)
                        val amount = (row.data["amount"] as? Number)?.toDouble() ?: 0.0
                        if (amount > 0) Text(java.text.NumberFormat.getCurrencyInstance(java.util.Locale.CANADA).format(amount), color = DoorTreeTheme.textPrimary)
                        Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(row.createdAt)), fontSize = 12.sp, color = DoorTreeTheme.textSecondary)
                    }
                    if (!row.read) TextButton(onClick = { scope.launch { notifications.mark(listOf(row.key)) } }) { Text(L("landlord_notifications.mark_read")) }
                }
            }
            if (notifications.loading || opening) item { CircularProgressIndicator() }
            item { TextButton(onClick = { scope.launch { notifications.load(reset = true) } }) { Text(L("landlord.refresh")) } }
            if (notifications.hasMore) item { TextButton(onClick = { scope.launch { notifications.load() } }, enabled = !notifications.loading) { Text(L("notifications.show_more")) } }
        }
    }
    request?.let { resolved ->
        val record = resolved.optJSONObject("record")?.landlordNativeMap().orEmpty()
        if (resolved.optString("route") == "maintenance") {
            val property = resolved.optString("propertyId")
            PropertyMaintenanceDialog(FirebaseAuth.getInstance().currentUser?.uid.orEmpty(), property, PropertyRequest(resolved.optString("recordId"), resolved.optString("sourcePath"), record), LandlordRecordSupport.records(store.propertyRecords[property]?.get("concierge")), onDismiss = { request = null })
        } else AlertDialog(onDismissRequest = { request = null }, title = { Text(LandlordRecordSupport.text(record["title"])) }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("tenant", "property", "unit", "status", "priority", "description").forEach { key -> val value = LandlordRecordSupport.text(record[key]); if (value.isNotBlank()) Text(value) }
            }
        }, confirmButton = { TextButton(onClick = { request = null }) { Text(L("landlord.close")) } })
    }
}

@Composable
internal fun LandlordNotificationsMenuView(notifications: LandlordNotificationStore, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { notifications.loadPreferences() }
    val categories = listOf("messages", "maintenance", "requests", "paymentFailures", "overdueRent", "leaseSigning", "renewals", "paymentSummaries", "documentReads")
    @Composable fun toggle(key: String) {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(L("landlord_notifications.preference.$key"), modifier = Modifier.weight(1f), color = DoorTreeTheme.textPrimary)
            Switch(notifications.enabled(key), onCheckedChange = { value -> scope.launch { notifications.save(key, value) } }, enabled = key !in notifications.saving && notifications.preferences.isNotEmpty())
        }
    }
    LazyColumn(Modifier.fillMaxSize().background(DoorTreeTheme.backgroundPrimary).topSafeAreaPadding().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(systemIcon("chevron.left"), L("notification_settings.back"), tint = DoorTreeTheme.textPrimary) }
            Text(L("landlord_notifications.settings"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = DoorTreeTheme.textPrimary)
        } }
        items(categories) { key -> toggle(key) }
        item { Text(L("landlord_notifications.preferences_footer"), color = DoorTreeTheme.textSecondary, fontSize = 12.sp) }
        item { Text(L("landlord_notifications.quiet_hours"), color = DoorTreeTheme.textPrimary, fontWeight = FontWeight.Bold); toggle("quietHours") }
        if (notifications.enabled("quietHours")) {
            items(listOf("quietStart", "quietEnd")) { key ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(L("landlord_notifications.preference.$key") + ": %02d:00".format(notifications.hour(key)), modifier = Modifier.weight(1f), color = DoorTreeTheme.textPrimary)
                    TextButton(onClick = { scope.launch { notifications.save(key, (notifications.hour(key) + 23) % 24) } }, enabled = key !in notifications.saving) { Text("−") }
                    TextButton(onClick = { scope.launch { notifications.save(key, (notifications.hour(key) + 1) % 24) } }, enabled = key !in notifications.saving) { Text("+") }
                }
            }
            item { toggle("urgentBypass") }
        }
        item {
            Text(notifications.preferences["timeZone"]?.toString() ?: "America/Toronto", color = DoorTreeTheme.textSecondary)
            TextButton(onClick = { scope.launch { notifications.save("timeZone", java.util.TimeZone.getDefault().id) } }) { Text(L("landlord_notifications.use_timezone")) }
        }
        notifications.error?.let { error -> item {
            Text(error, color = DoorTreeTheme.destructive)
            TextButton(onClick = { scope.launch { notifications.loadPreferences() } }) { Text(L("landlord.retry")) }
        } }
        if (notifications.saving.isNotEmpty()) item { Text(L("notification_settings.saving"), color = DoorTreeTheme.textSecondary) }
        item { OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text(L("notification_settings.system_settings")) } }
    }
}
