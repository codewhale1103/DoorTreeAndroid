package codewhale.doortreeandroid

import androidx.compose.runtime.*
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.*
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.landlordNativeMap(): Map<String, Any?> = keys().asSequence().associateWith { key ->
    fun native(value: Any?): Any? = when (value) {
        JSONObject.NULL -> null
        is JSONObject -> value.landlordNativeMap()
        is JSONArray -> (0 until value.length()).map { native(value.opt(it)) }
        else -> value
    }
    native(opt(key))
}
internal data class LandlordNotification(val data: Map<String, Any?>) {
    val key get() = text("key")
    val kind get() = text("kind")
    val read get() = (data["readAt"] as? Number)?.toLong()?.let { it > 0 } ?: false
    val createdAt get() = (data["createdAt"] as? Number)?.toLong() ?: 0L
    fun text(key: String) = LandlordRecordSupport.text(data[key])
}
internal class LandlordNotificationStore {
    var rows by mutableStateOf<List<LandlordNotification>>(emptyList())
        private set
    var unreadCount by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var preferences by mutableStateOf<Map<String, Any?>>(emptyMap())
        private set
    var saving by mutableStateOf<Set<String>>(emptySet())
        private set
    var unreadOnly = false
    var propertyId = ""
    private var cursor: String? = null
    private var generation = 0
    private var uid: String? = null
    private var query: Query? = null
    private var observer: ValueEventListener? = null

    fun start() {
        val current = FirebaseAuth.getInstance().currentUser?.uid ?: return
        if (uid == current) return
        stop(); uid = current
        query = FirebaseDatabase.getInstance(FirebaseConfig.databaseUrl).reference.child("landlordNotifications/$current/index").orderByValue().equalTo(0.0)
        observer = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) { unreadCount = snapshot.childrenCount.toInt() }
            override fun onCancelled(error: DatabaseError) { this@LandlordNotificationStore.error = L("landlord_notifications.error") }
        }
        query?.addValueEventListener(observer!!)
    }
    fun stop() {
        observer?.let { query?.removeEventListener(it) }
        observer = null; query = null; uid = null; rows = emptyList(); unreadCount = 0; preferences = emptyMap(); generation++
    }
    suspend fun call(data: JSONObject): JSONObject {
        val user = FirebaseAuth.getInstance().currentUser ?: error("Sign in to view notifications")
        val token = user.getIdToken(false).await().token ?: error("Sign in again")
        val result = FirebaseRestClient().callPaymentFunction("landlordNotificationAction", Json.parseToJsonElement(data.toString()).jsonObject, token)
        check(FirebaseAuth.getInstance().currentUser?.uid == user.uid)
        return JSONObject(result.toString())
    }
    suspend fun load(reset: Boolean = false) {
        if (reset) { generation++; cursor = null; rows = emptyList() } else if (loading) return
        val version = generation
        loading = true; error = null
        try {
            val input = JSONObject().put("action", "page").put("propertyId", propertyId).put("unreadOnly", unreadOnly)
            cursor?.let { input.put("cursor", it) }
            val result = call(input)
            if (version != generation) return
            val values = result.optJSONArray("records") ?: JSONArray()
            val existing = rows.map { it.key }.toSet()
            rows = rows + (0 until values.length()).map { LandlordNotification(values.getJSONObject(it).landlordNativeMap()) }.filter { it.key !in existing }
            cursor = result.optString("nextCursor").takeIf { it.isNotBlank() && it != "null" }
            hasMore = result.optBoolean("hasMore")
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { if (version == generation) error = L("landlord_notifications.error") }
        finally { if (version == generation) loading = false }
    }
    private fun markLocal(keys: List<String>) {
        rows = rows.map { if (it.key in keys) LandlordNotification(it.data + ("readAt" to System.currentTimeMillis())) else it }
    }
    suspend fun mark(keys: List<String>) {
        try { call(JSONObject().put("action", "read").put("keys", JSONArray(keys))); markLocal(keys) }
        catch (_: Exception) { error = L("landlord_notifications.error") }
    }
    suspend fun markAll() {
        val cutoff = System.currentTimeMillis().toString().padStart(13, '0') + "_" + "f".repeat(64)
        try {
            var more = true; var batches = 0
            while (more && batches++ < 50) more = call(JSONObject().put("action", "readAll").put("cutoff", cutoff)).optBoolean("hasMore")
            load(reset = true)
        } catch (_: Exception) { error = L("landlord_notifications.error") }
    }
    suspend fun resolve(key: String): JSONObject {
        val result = call(JSONObject().put("action", "resolve").put("key", key)); markLocal(listOf(key)); return result
    }
    suspend fun loadPreferences() {
        try { preferences = call(JSONObject().put("action", "settings")).landlordNativeMap(); error = null }
        catch (_: Exception) { error = L("landlord_notifications.error") }
    }
    fun enabled(key: String) = preferences[key] as? Boolean ?: (key != "documentReads" && key != "urgentBypass" && key != "quietHours")
    fun hour(key: String) = (preferences[key] as? Number)?.toInt() ?: if (key == "quietStart") 22 else 8
    suspend fun save(key: String, value: Any) {
        if (key in saving) return
        val previous = preferences[key]
        preferences = preferences + (key to value); saving = saving + key; error = null
        try { call(JSONObject().put("action", "saveSettings").put("settings", JSONObject().put(key, value))) }
        catch (_: Exception) { preferences = preferences + (key to previous); error = L("notification_settings.save_error") }
        finally { saving = saving - key }
    }
}
