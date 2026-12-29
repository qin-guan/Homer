package io.github.qin_guan.homer.apps.core

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.homer.Metrics
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import kotlinx.serialization.json.JsonPrimitive

private val EVENT_TYPE = stringKey("ha.event_type")
private val DOMAIN = stringKey("ha.domain")

/** Counts Home Assistant bus traffic by event type and, for state changes, entity domain. */
suspend fun HearthApp.homeAssistantEventMetrics() {
    // Only event type and entity domain are tagged: per-entity or friendly-name tags would multiply the series count.
    events().subscribe { event ->
        val entityId = (event.data["entity_id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val domain = if (event.type == "state_changed" && entityId != null) {
            entityId.substringBefore('.').takeIf { entityId.indexOf('.') > 0 } ?: "unknown"
        } else {
            "none"
        }
        Metrics.homeAssistantEvents.add(1, Attributes.of(EVENT_TYPE, event.type, DOMAIN, domain))
    }
}
