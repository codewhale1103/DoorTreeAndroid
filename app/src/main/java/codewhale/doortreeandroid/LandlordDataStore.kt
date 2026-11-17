package codewhale.doortreeandroid

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.tasks.await
import java.time.Instant
import kotlin.math.roundToInt

data class LandlordProperty(
    val id: String,
    val name: String,
    val address: String,
    val unitCount: Int,
    val occupiedCount: Int
)

data class LandlordTenant(
    val id: String,
    val name: String,
    val propertyName: String,
    val unit: String,
    val email: String,
    val phone: String,
    val leaseEnd: String,
    val monthlyRent: Double,
    val active: Boolean
)

data class LandlordMessage(
    val attachments: List<ChatAttachment> = emptyList(),
    val id: String,
    val text: String,
    val sentAt: String,
    val isIncoming: Boolean,
    val isRead: Boolean
)

data class LandlordConversation(
    val id: String,
    val name: String,
    val propertyName: String,
    val unit: String,
    val preview: String,
    val updatedAt: Long,
    val unreadCount: Int,
    val messages: List<LandlordMessage>
)

data class LandlordRequest(
    val id: String,
    val title: String,
    val description: String,
    val tenant: String,
    val property: String,
    val unit: String,
    val date: String,
    val status: String,
    val priority: String,
    val type: String = "request",
    val sourcePath: String = "",
    val propertyId: String = ""
) { val isClosed: Boolean get() = LandlordRecordSupport.isClosed(status) }

data class LandlordEvent(
    val id: String,
    val title: String,
    val startDate: String,
    val property: String,
    val unit: String,
    val tenant: String,
    val status: String,
    val notes: String
)

data class LandlordRentCharge(
    val id: String,
    val tenantName: String,
    val tenantUid: String,
    val dueDate: String,
    val amount: Double,
    val balance: Double,
    val status: String,
    val propertyId: String,
    val propertyName: String,
    val unitNumber: String,
    val paidAt: String,
    val paymentMethod: String,
    val paymentHistory: List<LandlordRentPayment>
)

data class LandlordRentPayment(val id: String, val date: String, val amount: Double, val method: String)

class LandlordDataStore {
    private val database = FirebaseDatabase.getInstance(FirebaseConfig.databaseUrl).reference
    private val observers = mutableListOf<Pair<DatabaseReference, ValueEventListener>>()
    private val received = mutableSetOf<String>()
    private var activeUid: String? = null

    var firstName by mutableStateOf("")
        private set
    var properties by mutableStateOf<List<LandlordProperty>>(emptyList())
        private set
    var propertyRecords by mutableStateOf<Map<String, Map<String, Any?>>>(emptyMap())
        private set
    var tenants by mutableStateOf<List<LandlordTenant>>(emptyList())
        private set
    var tenantRecords by mutableStateOf<Map<String, Map<String, Any?>>>(emptyMap())
        private set
    var conversations by mutableStateOf<List<LandlordConversation>>(emptyList())
        private set
    var openMaintenanceCount by mutableStateOf(0)
        private set
    var openInboxCount by mutableStateOf(0)
        private set
    private var rawTenants: Any? = null
    private var rawMessages: Any? = null
    private val sectionErrors = mutableMapOf<String, String>()
    var events by mutableStateOf<List<LandlordEvent>>(emptyList())
        private set
    var rentCharges by mutableStateOf<List<LandlordRentCharge>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var loadError by mutableStateOf<String?>(null)
        private set

    val unreadMessageCount: Int get() = conversations.sumOf { it.unreadCount }
    val openRequestCount: Int get() = openMaintenanceCount + openInboxCount
    val totalUnitCount: Int get() = properties.sumOf { it.unitCount }
    val occupiedUnitCount: Int get() = properties.sumOf { it.occupiedCount }
    val occupancyPercent: Int get() = if (totalUnitCount > 0) (occupiedUnitCount * 100.0 / totalUnitCount).roundToInt() else 0
    val activeTenantCount: Int get() = tenants.count { it.active }

    fun start(uid: String) {
        if (activeUid == uid) return
        stop()
        activeUid = uid
        isLoading = true
        loadError = null
        observe("firstName") { firstName = it as? String ?: "" }
        observe("properties") {
            properties = parseLandlordProperties(it)
            propertyRecords = records(it).toMap()
            rebuildPeople()
        }
        observe("tenants") {
            rawTenants = it
            rebuildPeople()
        }
        observe("messages") { rawMessages = it; rebuildPeople() }
        observe("landlordRequestOpenKeys/inbox") { openInboxCount = (it as? Map<*, *>)?.size ?: 0 }
        observe("landlordRequestOpenKeys/maintenance") { openMaintenanceCount = (it as? Map<*, *>)?.size ?: 0 }
        observe("calendar") { events = parseLandlordEvents(it) }
        observe("rent/ledger") { rentCharges = parseLandlordRentCharges(it) }
    }

    fun stop() {
        observers.forEach { (reference, listener) -> reference.removeEventListener(listener) }
        observers.clear()
        received.clear()
        activeUid = null
        firstName = ""
        properties = emptyList()
        propertyRecords = emptyMap()
        tenants = emptyList()
        tenantRecords = emptyMap()
        conversations = emptyList()
        openInboxCount = 0
        openMaintenanceCount = 0
        rawTenants = null
        rawMessages = null
        sectionErrors.clear()
        events = emptyList()
        rentCharges = emptyList()
        isLoading = false
        loadError = null
    }

    fun conversationId(tenantId: String): String? {
        val authUid = LandlordRecordSupport.text(tenantRecords[tenantId]?.get("authUserId"))
        return conversations.firstOrNull { it.id == tenantId || (authUid.isNotBlank() && it.id == authUid) }?.id
    }
    private fun rebuildPeople() {
        tenantRecords = LandlordRecordSupport.tenants(rawTenants, propertyRecords)
        tenants = parseLandlordTenants(tenantRecords)
        activeUid?.let { conversations = parseLandlordConversations(rawMessages, it, tenantRecords) }
    }

    fun reload() {
        val uid = activeUid ?: return
        stop()
        start(uid)
    }

    suspend fun sendMessage(participantUid: String, rawText: String, files: List<PendingChatAttachment> = emptyList()) {
        val uid = activeUid ?: return
        val text = rawText.trim()
        if (text.isEmpty() && files.isEmpty()) return
        val timestamp = System.currentTimeMillis()
        val sentAt = Instant.ofEpochMilli(timestamp).toString()
        val messageId = database.push().key ?: return
        val attachments = ChatAttachmentService.upload(files, uid, participantUid, messageId)
        val preview = ChatAttachmentService.preview(text, attachments)
        val tenantMessage = mutableMapOf<String, Any>(
            "text" to text,
            "senderUserId" to uid,
            "senderRole" to "landlord",
            "timestamp" to timestamp,
            "sentAt" to sentAt,
            "read" to false
        )
        if (attachments.isNotEmpty()) tenantMessage["attachments"] = attachments.mapIndexed { index, item -> "attachment$index" to item.payload() }.toMap()
        val landlordPath = "users/$uid/messages/$participantUid"
        val tenantPath = "users/$participantUid/messages/$uid"
        database.updateChildren(mapOf(
            "$landlordPath/messages/$messageId" to tenantMessage.plus("read" to true),
            "$landlordPath/lastMessage" to preview,
            "$landlordPath/lastMessageTimestamp" to timestamp,
            "$landlordPath/updatedAt" to timestamp,
            "$landlordPath/participantId" to participantUid,
            "$tenantPath/messages/$messageId" to tenantMessage,
            "$tenantPath/lastMessage" to preview,
            "$tenantPath/lastMessageTimestamp" to timestamp,
            "$tenantPath/updatedAt" to timestamp,
            "$tenantPath/participantId" to uid
        )).await()
    }

    fun markConversationRead(conversation: LandlordConversation) {
        val uid = activeUid ?: return
        val updates = conversation.messages
            .filter { it.isIncoming && !it.isRead }
            .associate { "users/$uid/messages/${conversation.id}/messages/${it.id}/read" to true }
        if (updates.isNotEmpty()) database.updateChildren(updates)
    }

    private fun observe(path: String, update: (Any?) -> Unit) {
        val uid = activeUid ?: return
        val reference = database.child("users").child(uid).child(path)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (activeUid != uid) return
                update(snapshot.value)
                sectionErrors.remove(path)
                loadError = sectionErrors.values.sorted().joinToString("\n").ifBlank { null }
                received.add(path)
                isLoading = received.size < 8
            }

            override fun onCancelled(error: DatabaseError) {
                if (activeUid != uid) return
                sectionErrors[path] = "$path: ${error.message}"
                loadError = sectionErrors.values.sorted().joinToString("\n")
                received.add(path)
                isLoading = received.size < 8
            }
        }
        reference.addValueEventListener(listener)
        observers.add(reference to listener)
    }
}

private fun records(value: Any?): List<Pair<String, Map<String, Any?>>> = when (value) {
    is Map<*, *> -> value.mapNotNull { (key, item) ->
        val record = item as? Map<*, *> ?: return@mapNotNull null
        key.toString() to record.entries.associate { it.key.toString() to it.value }
    }
    is List<*> -> value.mapIndexedNotNull { index, item ->
        val record = item as? Map<*, *> ?: return@mapIndexedNotNull null
        index.toString() to record.entries.associate { it.key.toString() to it.value }
    }
    else -> emptyList()
}

private fun children(value: Any?): List<Pair<String, Any?>> = when (value) {
    is Map<*, *> -> value.map { it.key.toString() to it.value }
    is List<*> -> value.mapIndexed { index, item -> index.toString() to item }
    else -> emptyList()
}

private fun Map<String, Any?>.string(key: String): String = LandlordRecordSupport.text(this[key])
private fun Map<String, Any?>.number(key: String): Double = when (val value = this[key]) {
    is Number -> value.toDouble()
    is String -> value.toDoubleOrNull() ?: 0.0
    else -> 0.0
}

internal fun parseLandlordProperties(value: Any?): List<LandlordProperty> = records(value).map { (id, record) ->
    val units = records(record["units"])
    LandlordProperty(
        id = id,
        name = record.string("propertyName").ifBlank { "Property" },
        address = listOf(record.string("streetAddress"), record.string("city")).filter(String::isNotBlank).joinToString(", "),
        unitCount = maxOf(record.number("numberOfUnits").toInt(), units.size),
        occupiedCount = units.count { (_, unit) ->
            LandlordRecordSupport.isOccupied(unit)
        }
    )
}.sortedBy { it.name.lowercase() }

internal fun parseLandlordTenants(value: Any?): List<LandlordTenant> = records(value).map { (id, record) ->
    LandlordTenant(
        id = id,
        name = listOf(record.string("firstName"), record.string("lastName")).filter(String::isNotBlank).joinToString(" ").ifBlank { "Tenant" },
        propertyName = record.string("propertyName"),
        unit = record.string("unitNumber").ifBlank { record.string("unit") },
        email = record.string("email"),
        phone = record.string("phoneNumber"),
        leaseEnd = record.string("leaseEnd"),
        monthlyRent = record.number("rentAmount"),
        active = LandlordRecordSupport.isActive(record)
    )
}.sortedBy { it.name.lowercase() }

internal fun parseLandlordConversations(value: Any?, ownerUid: String, directory: Map<String, Map<String, Any?>>): List<LandlordConversation> = records(value).map { (id, record) ->
    val person = LandlordRecordSupport.participant(id, directory)
    val name = listOf(person.string("firstName"), person.string("lastName")).filter(String::isNotBlank).joinToString(" ")
    val messages = records(record["messages"]).map { (messageId, message) ->
        LandlordMessage(
            attachments = ChatAttachment.parse(message["attachments"]),
            id = messageId,
            text = message.string("text"),
            sentAt = LandlordRecordSupport.date(LandlordRecordSupport.first(message, "sentAt", "timestamp")),
            isIncoming = message.string("senderUserId") != ownerUid,
            isRead = message["read"] == true
        )
    }.sortedBy { LandlordRecordSupport.millis(it.sentAt) }
    LandlordConversation(
        id = id,
        name = record.string("participantName").ifBlank { name.ifBlank { "Tenant" } },
        propertyName = record.string("propertyName").ifBlank { person.string("propertyName") },
        unit = record.string("unitNumber").ifBlank { LandlordRecordSupport.first(person, "unitNumber", "unit") },
        preview = record.string("lastMessage").ifBlank { messages.lastOrNull()?.let { ChatAttachmentService.preview(it.text, it.attachments) }.orEmpty() },
        updatedAt = maxOf(LandlordRecordSupport.millis(record["updatedAt"]), LandlordRecordSupport.millis(record["lastMessageTimestamp"]), LandlordRecordSupport.millis(messages.lastOrNull()?.sentAt)),
        unreadCount = messages.count { it.isIncoming && !it.isRead },
        messages = messages
    )
}.sortedByDescending { it.updatedAt }

internal fun parseLandlordRequests(value: Any?, maintenance: Boolean = false, completed: Boolean = false): List<LandlordRequest> =
    LandlordRecordSupport.requestRecords(value).map { (id, request) ->
        LandlordRequest(id = id, title = if (maintenance) LandlordRecordSupport.first(request, "issue", "title", "category") else LandlordRecordSupport.first(request, "title", "category"),
            description = request.string("description"), tenant = LandlordRecordSupport.first(request, "tenant", "tenantName"),
            property = LandlordRecordSupport.first(request, "property", "propertyName"), unit = LandlordRecordSupport.first(request, "unit", "unitNumber"),
            date = LandlordRecordSupport.date(LandlordRecordSupport.first(request, "createdAt", "date")), status = if (completed) "completed" else request.string("status").ifBlank { "new" },
            priority = request.string("priority"), type = if (maintenance) "maintenance" else request.string("type"))
    }.sortedByDescending { it.date }.distinctBy { it.id }

internal fun parseLandlordEvents(value: Any?): List<LandlordEvent> = buildList {
    records(value).filter { it.first.toIntOrNull() != null }.forEach { (year, days) ->
        children(days).forEach { (day, events) ->
            records(events).forEach { (id, event) ->
                add(LandlordEvent(
                    id = "$year-$day-$id",
                    title = event.string("title").ifBlank { "Event" },
                    startDate = LandlordRecordSupport.eventDate(event, "$year-$day"),
                    property = event.string("property"),
                    unit = event.string("unit"),
                    tenant = event.string("tenant"),
                    status = event.string("status"),
                    notes = event.string("notes")
                ))
            }
        }
    }
}.sortedBy { it.startDate }

internal fun parseLandlordRentCharges(value: Any?): List<LandlordRentCharge> = buildList {
    records(value).forEach { (_, month) ->
        records(month).forEach { (id, charge) ->
            add(LandlordRentCharge(
                id = id,
                tenantName = charge.string("tenantName"),
                tenantUid = charge.string("tenantUid"),
                dueDate = charge.string("dueDate"),
                amount = charge.number("amount"),
                balance = if (charge["balance"] == null) { if (charge.string("status") == "paid") 0.0 else charge.number("amount") } else charge.number("balance"),
                status = charge.string("status"),
                propertyId = charge.string("propertyId"),
                propertyName = charge.string("propertyName"),
                unitNumber = charge.string("unitNumber"),
                paidAt = charge.string("paidAt"),
                paymentMethod = charge.string("paymentMethod"),
                paymentHistory = records(charge["paymentHistory"]).map { (paymentId, payment) ->
                    LandlordRentPayment(paymentId, LandlordRecordSupport.date(LandlordRecordSupport.first(payment, "receivedAt", "date", "paidAt")), payment.number("amount"), LandlordRecordSupport.first(payment, "method", "paymentMethod"))
                }.sortedBy { it.date }
            ))
        }
    }
}.sortedByDescending { it.dueDate }
