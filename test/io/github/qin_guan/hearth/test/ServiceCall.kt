package io.github.qin_guan.hearth.test

import io.github.qin_guan.hearth.protocol.Target
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A `call_service` command received by [FakeHomeAssistant]. */
public data class ServiceCall(
    val domain: String,
    val service: String,
    val data: JsonObject,
    val target: Target?,
    val returnResponse: Boolean,
) {
    /** Entities named by the target or by `entity_id` in the data. Areas etc. are not expanded. */
    val entityIds: List<String>
        get() {
            val fromData = when (val id = data["entity_id"]) {
                is JsonPrimitive -> listOf(id.content)
                is JsonArray -> id.filterIsInstance<JsonPrimitive>().map { it.content }
                else -> emptyList()
            }
            return (target?.entityIds.orEmpty() + fromData).distinct()
        }
}
