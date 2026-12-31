package io.github.qin_guan.hearth.test

import io.github.qin_guan.hearth.protocol.EntityState
import io.github.qin_guan.hearth.protocol.HaCommandException
import io.github.qin_guan.hearth.protocol.HaConnectionException
import io.github.qin_guan.hearth.protocol.Target
import io.github.qin_guan.hearth.transport.HaTransport
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Clock

/**
 * An in-memory Home Assistant that speaks the parts of the WebSocket API Hearth uses.
 *
 * `input_boolean` services always change the state, so app toggles work. Other services
 * are only recorded, unless [simulateServices] is set or a handler is added with
 * [onService]. Unknown commands fail with `unknown_command`, like the real thing.
 *
 * @param clock Stamps states and events.
 */
public class FakeHomeAssistant(private val clock: Clock = Clock.System) : HaTransport {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val _connected = MutableStateFlow(true)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private class Subscription(val type: String, val payload: JsonObject) {
        val events = Channel<JsonObject>(Channel.UNLIMITED)
    }

    private val subscriptions = CopyOnWriteArrayList<Subscription>()
    private val states = ConcurrentHashMap<String, EntityState>()
    private val handlers = ConcurrentHashMap<Pair<String, String>, suspend (ServiceCall) -> JsonElement?>()
    private val contextIds = AtomicLong()
    private val recordedCalls = CopyOnWriteArrayList<ServiceCall>()
    private val recordedEvents = CopyOnWriteArrayList<Pair<String, JsonObject>>()

    /**
     * Whether `turn_on`, `turn_off` and `toggle` update the state of existing lights,
     * switches, fans, sirens, humidifiers, automations and media players.
     */
    public var simulateServices: Boolean = false

    /** Every service call received, oldest first. */
    public val serviceCalls: List<ServiceCall> get() = recordedCalls.toList()

    /** Events fired by clients with `fire_event`, as type and data. */
    public val firedEvents: List<Pair<String, JsonObject>> get() = recordedEvents.toList()

    /** The result of `get_config`. */
    public var config: JsonObject = buildJsonObject {
        put("location_name", "Test Home")
        put("latitude", 0.0)
        put("longitude", 0.0)
        put("time_zone", "UTC")
        put("version", "0.0.0")
        put("state", "RUNNING")
    }

    /** Answers `render_template`. By default the template is returned unrendered. */
    public var templateRenderer: (template: String, variables: JsonObject?) -> JsonElement =
        { template, _ -> JsonPrimitive(template) }

    /**
     * Results of the `config/<name>_registry/list` commands, keyed by `area`, `device`,
     * `entity`, `floor` or `label`. Empty unless set.
     */
    public val registries: MutableMap<String, JsonArray> = ConcurrentHashMap()

    /** The current state of an entity, or null if it does not exist. */
    public fun state(entityId: String): EntityState? = states[entityId]

    /**
     * Creates or updates an entity, publishing `state_changed`. As in Home Assistant,
     * nothing happens if neither state nor attributes differ.
     */
    public fun setState(entityId: String, state: String, attributes: JsonObject = JsonObject(emptyMap())) {
        val old = states[entityId]
        if (old != null && old.state == state && old.attributes == attributes) return
        val now = clock.now()
        val lastChanged = if (old?.state == state) old.lastChanged else now
        val new = EntityState(entityId, state, attributes, lastChanged = lastChanged, lastUpdated = now)
        states[entityId] = new
        publishStateChanged(entityId, old, new)
    }

    /** Removes an entity, publishing `state_changed` without a new state. */
    public fun removeEntity(entityId: String) {
        val old = states.remove(entityId) ?: return
        publishStateChanged(entityId, old, null)
    }

    /** Puts an event on the bus, reaching matching `subscribe_events` subscriptions. */
    public fun fireEvent(type: String, data: JsonObject = JsonObject(emptyMap())) {
        val event = buildJsonObject {
            put("event_type", type)
            put("data", data)
            put("origin", "LOCAL")
            put("time_fired", clock.now().toString())
            put("context", newContext())
        }
        deliver(event) { it.type == "subscribe_events" && it.payload.string("event_type").let { t -> t == null || t == type } }
    }

    /**
     * Fires `subscribe_trigger` subscriptions, which receive [variables] as the event's
     * `variables`. Hearth does not evaluate triggers; pick the subscriptions with [matching].
     *
     * @param matching Receives the subscribed trigger (an object, or an array of them).
     */
    public fun fireTrigger(variables: JsonObject, matching: (trigger: JsonElement) -> Boolean = { true }) {
        val event = buildJsonObject {
            put("variables", variables)
            put("context", newContext())
        }
        deliver(event) { sub -> sub.type == "subscribe_trigger" && sub.payload["trigger"]?.let(matching) == true }
    }

    /** Delivers a message to the `mqtt` triggers subscribed to exactly [topic]. */
    public fun receiveMqtt(topic: String, payload: String) {
        val variables = buildJsonObject {
            putJsonObject("trigger") {
                put("platform", "mqtt")
                put("topic", topic)
                put("payload", payload)
            }
        }
        fireTrigger(variables) { trigger ->
            val triggers = trigger as? JsonArray ?: listOf(trigger)
            triggers.any { it is JsonObject && it.string("topic") == topic }
        }
    }

    /**
     * Handles calls of one service, replacing any built-in behaviour. The handler may
     * change states; what it returns is the response of a `return_response` call.
     * Throw [HaCommandException] to make the call fail.
     */
    public fun onService(domain: String, service: String, handler: suspend (ServiceCall) -> JsonElement?) {
        handlers[domain to service] = handler
    }

    /** Forgets the calls recorded so far. */
    public fun clearServiceCalls() {
        recordedCalls.clear()
    }

    /**
     * Drops the connection: commands fail and events are lost until [reconnect].
     * Let coroutines run in between so that the change is noticed.
     */
    public fun disconnect() {
        _connected.value = false
    }

    /** Restores the connection, after which Hearth reloads all states. */
    public fun reconnect() {
        _connected.value = true
    }

    override suspend fun command(type: String, payload: JsonObject): JsonElement {
        if (!connected.value) throw HaConnectionException("Not connected")
        return when (type) {
            "ping" -> JsonNull

            "get_states" -> JsonArray(states.values.map { json.encodeToJsonElement(it) })

            "get_config" -> config

            "call_service" -> callService(payload)

            "fire_event" -> {
                val eventType = payload.required("event_type")
                val data = payload["event_data"] as? JsonObject ?: JsonObject(emptyMap())
                recordedEvents += eventType to data
                fireEvent(eventType, data)
                buildJsonObject { put("context", newContext()) }
            }

            "render_template" -> render(payload)

            "input_boolean/create" -> createToggle(payload)

            "input_boolean/list" -> buildJsonArray {
                states.keys.filter { it.startsWith(TOGGLE_PREFIX) }.sorted().forEach { entityId ->
                    add(
                        buildJsonObject {
                            put("id", entityId.removePrefix(TOGGLE_PREFIX))
                            put("name", entityId.removePrefix(TOGGLE_PREFIX))
                        },
                    )
                }
            }

            "input_boolean/delete" -> {
                removeEntity(TOGGLE_PREFIX + payload.required("input_boolean_id"))
                JsonNull
            }

            "unsubscribe_events" -> JsonNull

            else -> registry(type) ?: throw unknownCommand(type)
        }
    }

    override fun subscribe(type: String, payload: JsonObject): Flow<JsonObject> = flow {
        if (type !in SUBSCRIPTION_TYPES) throw unknownCommand(type)
        val subscription = Subscription(type, payload)
        subscriptions += subscription
        try {
            if (type == "render_template") {
                subscription.events.trySend(buildJsonObject { put("result", render(payload)) })
            }
            for (event in subscription.events) emit(event)
        } finally {
            subscriptions -= subscription
        }
    }

    override suspend fun close() {
        _connected.value = false
        subscriptions.forEach { it.events.close() }
    }

    private suspend fun callService(payload: JsonObject): JsonElement {
        val call = ServiceCall(
            domain = payload.required("domain"),
            service = payload.required("service"),
            data = payload["service_data"] as? JsonObject ?: JsonObject(emptyMap()),
            target = payload["target"]?.let { json.decodeFromJsonElement(Target.serializer(), it) },
            returnResponse = payload.string("return_response") == "true",
        )
        recordedCalls += call
        val handler = handlers[call.domain to call.service]
        val response = if (handler != null) {
            handler(call)
        } else {
            simulate(call)
            null
        }
        return buildJsonObject {
            put("context", newContext())
            if (call.returnResponse) put("response", response ?: JsonObject(emptyMap()))
        }
    }

    private fun simulate(call: ServiceCall) {
        call.entityIds.forEach { entityId ->
            val domain = entityId.substringBefore('.')
            if (call.domain != domain && call.domain != "homeassistant") return@forEach
            if (domain != "input_boolean" && !(simulateServices && domain in TOGGLEABLE)) return@forEach
            val current = states[entityId] ?: return@forEach
            val on = when (call.service) {
                "turn_on" -> true
                "turn_off" -> false
                "toggle" -> current.state == "off"
                else -> return@forEach
            }
            val attributes = if (on && domain == "light") {
                JsonObject(current.attributes + call.data.filterKeys { it in LIGHT_ATTRIBUTES })
            } else {
                current.attributes
            }
            setState(entityId, if (on) "on" else "off", attributes)
        }
    }

    private fun createToggle(payload: JsonObject): JsonElement {
        val name = payload.required("name")
        val id = name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        // New helpers start "off".
        setState(TOGGLE_PREFIX + id, "off", buildJsonObject { put("friendly_name", name) })
        return buildJsonObject {
            put("id", id)
            put("name", name)
        }
    }

    private fun render(payload: JsonObject): JsonElement = templateRenderer(payload.required("template"), payload["variables"] as? JsonObject)

    private fun registry(type: String): JsonArray? {
        val name = REGISTRY_LIST.matchEntire(type)?.groupValues?.get(1) ?: return null
        return registries[name] ?: JsonArray(emptyList())
    }

    private fun publishStateChanged(entityId: String, old: EntityState?, new: EntityState?) {
        fireEvent(
            "state_changed",
            buildJsonObject {
                put("entity_id", entityId)
                put("old_state", old?.let { json.encodeToJsonElement(it) } ?: JsonNull)
                put("new_state", new?.let { json.encodeToJsonElement(it) } ?: JsonNull)
            },
        )
    }

    private fun deliver(event: JsonObject, to: (Subscription) -> Boolean) {
        if (!connected.value) return
        subscriptions.filter(to).forEach { it.events.trySend(event) }
    }

    private fun newContext(): JsonObject = buildJsonObject {
        put("id", "fake-${contextIds.incrementAndGet()}")
        put("parent_id", JsonNull)
        put("user_id", JsonNull)
    }

    private fun unknownCommand(type: String) = HaCommandException("unknown_command", "Unknown command: $type")

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.required(key: String): String = string(key) ?: throw HaCommandException("invalid_format", "Missing '$key'")

    private companion object {
        const val TOGGLE_PREFIX = "input_boolean."
        val SUBSCRIPTION_TYPES = setOf("subscribe_events", "subscribe_trigger", "render_template")
        val TOGGLEABLE = setOf("light", "switch", "fan", "siren", "humidifier", "automation", "media_player")
        val LIGHT_ATTRIBUTES = setOf("brightness", "color_temp_kelvin", "rgb_color", "effect")
        val REGISTRY_LIST = Regex("config/(area|device|entity|floor|label)_registry/list")
    }
}
