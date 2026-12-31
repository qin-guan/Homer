package io.github.qin_guan.homer.apps.livingroom

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.hearth.entity.stateChanges
import io.github.qin_guan.hearth.flow.subscribe
import io.github.qin_guan.hearth.protocol.isOn
import io.github.qin_guan.homer.Home
import io.github.qin_guan.homer.codegen.Entities
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The Home Assistant Cast receiver, pychromecast's APP_HOMEASSISTANT_LOVELACE. */
internal const val DASHBOARD_APP_ID = "A078F6B0"

/** How long the hub must have been idle, after the dashboard or anything else left it, before recasting. */
internal val IDLE_BEFORE_CAST = 5.minutes

private val CHECK_INTERVAL = 1.minutes

/** The receiver takes a few seconds to launch, during which the hub still reports idle. */
private val CAST_COOLDOWN = 45.seconds

private val log = LoggerFactory.getLogger("io.github.qin_guan.homer.apps.livingroom.LivingRoomGoogleHome")

/**
 * Whether the hub is free for the dashboard: Home Assistant reports "off" while it shows its photo frame or its own
 * screens, and anything else cast to it reports a state of its own, so music or a video is never interrupted.
 *
 * @param idleFor How long the hub has been in its current state.
 */
internal fun shouldCast(occupied: Boolean, hubState: String?, appId: String?, idleFor: Duration): Boolean = occupied && hubState == "off" && appId != DASHBOARD_APP_ID && idleFor >= IDLE_BEFORE_CAST

/**
 * Keeps the Home Assistant dashboard on the living room Nest Hub while someone is in the living room. The hub closes
 * the cast on its own after a while and falls back to its photo frame; casting only when presence changed missed that
 * whenever presence was already on, and the photo frame stayed up. Instead the dashboard is cast whenever someone is
 * around and the hub has sat idle for a few minutes: checked when presence changes, and every minute in case a change
 * was missed or a cast didn't take.
 *
 * The hub's own screens (home controls, timers, the photo frame woken by a tap) read as idle to Home Assistant just
 * like the photo frame, so casting the moment the hub went idle took the screen back from whoever was tapping it.
 * Waiting for the hub to sit idle leaves it to them; someone walking in after a quiet spell still gets the dashboard
 * at once, since the hub has been idle all along.
 */
suspend fun HearthApp.livingRoomGoogleHome(home: Home) {
    val entities = Entities(hearth)
    val hub = entities.mediaPlayer.nesthub1cef
    // The FP2's general zone covers the whole open area; the living room zones also catch someone walking in
    // while it is already on.
    val presence = with(entities.binarySensor) {
        listOf(
            presenceSensorFp2B4c4PresenceSensor1,
            presenceSensorFp2B4c4PresenceSensor2,
            presenceSensorFp2B4c4PresenceSensor3,
            presenceSensorFp2B4c4PresenceSensor4,
            presenceSensorFp2B4c4PresenceSensor7,
        )
    }
    var lastCast: Instant? = null

    val ticks = flow {
        while (true) {
            emit(Unit)
            delay(CHECK_INTERVAL)
        }
    }
    // One subscriber, so checks never overlap. The hub's own changes aren't a trigger: a hub that has just changed
    // hasn't been idle long enough to cast to.
    val arrivals = presence.stateChanges().filter { it.stateValueChanged && it.new.isOn }.map { }

    merge(ticks, arrivals).subscribe {
        val now = home.clock.now()
        val idleFor = hub.state?.lastChanged?.let { now - it } ?: Duration.INFINITE
        if (!shouldCast(presence.any { it.isOn }, hub.state?.state, hub.attributes?.appId, idleFor)) return@subscribe
        if (lastCast?.let { now - it < CAST_COOLDOWN } == true) return@subscribe

        lastCast = now
        log.info("Casting the dashboard to the living room Nest Hub, which was idle for {} minutes", idleFor.inWholeMinutes)
        hub.playMedia(
            buildJsonObject {
                put("media_content_id", "google-home")
                put("media_content_type", "lovelace")
            },
        )
    }

    // Logged so a dashboard that drops out while being used can be told apart from one that times out.
    hub.stateValueChanges()
        .filter { it.old?.state == "playing" && hub.attributesOf(it.old)?.appId == DASHBOARD_APP_ID }
        .subscribe {
            log.info(
                "The dashboard left the living room Nest Hub, which is now {}; it is recast once the hub has been idle for {}",
                it.new?.state,
                IDLE_BEFORE_CAST,
            )
        }
}
