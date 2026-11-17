package codewhale.doortreeandroid

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal object LandlordRecordSupport {
    fun text(value: Any?): String = when(value) { is String -> value.trim(); is Number -> value.toString(); else -> "" }
    fun records(value: Any?): List<Pair<String, Map<String, Any?>>> = when(value) {
        is Map<*, *> -> value.mapNotNull { (key, row) -> (row as? Map<*, *>)?.let { key.toString() to it.entries.associate { entry -> entry.key.toString() to entry.value } } }
        is List<*> -> value.mapIndexedNotNull { index, row -> (row as? Map<*, *>)?.let { index.toString() to it.entries.associate { entry -> entry.key.toString() to entry.value } } }
        else -> emptyList()
    }
    fun first(record: Map<String, Any?>, vararg keys: String): String = keys.map { text(record[it]) }.firstOrNull { it.isNotBlank() }.orEmpty()
    fun propertyId(record: Map<String, Any?>): String = first(record, "propertyId", "property")
    fun isActive(record: Map<String, Any?>): Boolean = record["leaseEnded"] != true && propertyId(record).isNotBlank()
    fun isClosed(status: String): Boolean = status.trim().lowercase() in setOf("resolved", "completed", "complete", "closed", "cancelled", "canceled", "done")
    fun unitTenants(unit: Map<String, Any?>): List<Pair<String, Map<String, Any?>>> {
        val value = unit["tenants"] ?: unit["tenant"]
        val single = value as? Map<*, *>
        if (single != null && (single["firstName"] != null || single["lastName"] != null)) {
            val person = single.entries.associate { it.key.toString() to it.value }
            return listOf(first(person, "directoryId", "authUserId", "id") to person)
        }
        return records(value)
    }
    fun isOccupied(unit: Map<String, Any?>): Boolean = text(unit["status"]).equals("occupied", true)
        || unitTenants(unit).any { it.second["leaseEnded"] != true }
    fun tenants(directory: Any?, properties: Any?): Map<String, Map<String, Any?>> {
        val result = records(directory).toMap().toMutableMap()
        for ((propId, property) in records(properties)) for ((_, unit) in records(property["units"])) {
            for ((storedKey, person) in unitTenants(unit)) {
                val authId = text(person["authUserId"])
                val matching = result.entries.firstOrNull { authId.isNotBlank() && text(it.value["authUserId"]) == authId }?.key
                val key = text(person["directoryId"]).ifBlank { matching ?: storedKey }
                if (key.isBlank()) continue
                val stored = result[key].orEmpty()
                val assigned = propertyId(stored)
                if (assigned.isNotBlank() && assigned != propId) continue
                val combined = (person + stored).toMutableMap()
                if (combined["leaseEnded"] != true) {
                    if (propertyId(combined).isBlank()) combined["propertyId"] = propId
                    if (text(combined["propertyName"]).isBlank()) combined["propertyName"] = property["propertyName"]
                    if (first(combined, "unitNumber", "unit").isBlank()) combined["unitNumber"] = unit["unitNumber"] ?: unit["number"]
                    if (combined["rentAmount"] == null) combined["rentAmount"] = unit["rentAmount"]
                }
                result[key] = combined
            }
        }
        return result
    }
    fun participant(id: String, directory: Map<String, Map<String, Any?>>): Map<String, Any?> = directory[id]
        ?: directory.values.firstOrNull { text(it["authUserId"]) == id }.orEmpty()
    fun date(value: Any?, fallback: String = ""): String {
        val raw = text(value)
        val number = raw.toDoubleOrNull()
        return if (number != null && number > 0) Instant.ofEpochMilli((if (number > 10_000_000_000) number else number * 1000).toLong()).toString()
            else raw.ifBlank { fallback }
    }
    fun millis(value: Any?): Long {
        val raw = text(value)
        return raw.toDoubleOrNull()?.let { (if (it > 10_000_000_000) it else it * 1000).toLong() }
            ?: runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(0)
    }
    fun eventDate(record: Map<String, Any?>, fallback: String): String {
        val start = date(record["startDate"])
        val occurrence = date(record["occurrenceDate"], start.ifBlank { fallback })
        if (occurrence.isBlank()) return start
        // Calendar occurrences are stored at local midnight. Keep the event's scheduled time.
        if (record["allDay"] == true || !start.contains("T") || millis(start) <= 0) {
            return if (occurrence.contains("T")) fallback.take(10) else occurrence
        }
        return runCatching {
            val zone = ZoneId.systemDefault()
            val day = if (occurrence.contains("T")) Instant.parse(occurrence).atZone(zone).toLocalDate() else LocalDate.parse(occurrence)
            val time = Instant.parse(start).atZone(zone).toLocalTime()
            day.atTime(time).atZone(zone).toInstant().toString()
        }.getOrDefault(start)
    }
    fun requestRecords(value: Any?): List<Pair<String, Map<String, Any?>>> {
        val children: List<Pair<String, Any?>> = when(value) {
            is Map<*, *> -> value.map { it.key.toString() to it.value }
            is List<*> -> value.mapIndexed { index, child -> index.toString() to child }
            else -> emptyList()
        }
        return children.flatMap { (id, child) ->
            val record = (child as? Map<*, *>)?.entries?.associate { it.key.toString() to it.value }
            if (record != null && listOf("title", "issue", "description").any { record[it] is String }
                && listOf("status", "date", "createdAt", "tenant", "tenantUid", "property").any { record[it] != null }) listOf(id to record)
            else requestRecords(child)
        }
    }
}
