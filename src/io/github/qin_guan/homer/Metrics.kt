package io.github.qin_guan.homer

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.codegen.NumericSensorEntity
import io.opentelemetry.api.GlobalOpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.metrics.DoubleHistogram
import io.opentelemetry.api.metrics.LongCounter
import io.opentelemetry.api.metrics.Meter
import io.opentelemetry.api.metrics.ObservableDoubleMeasurement
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk
import kotlin.time.Duration
import kotlin.time.DurationUnit

/**
 * Home-level instruments, tagged by room or automation. They are no-ops until [start] finds an OTLP endpoint.
 * Observable instruments belong to the app that creates them: close them with [HearthApp.closeOnStop].
 */
object Metrics {
    val meter: Meter by lazy { GlobalOpenTelemetry.getMeter("Homer") }

    private val automationEvents: LongCounter by lazy {
        meter.counterBuilder("homer.automation.events").setUnit("{event}")
            .setDescription("Events evaluated by a Homer automation").build()
    }

    /** Tagged `ha.event_type` and `ha.domain`. Low cardinality on purpose. */
    val homeAssistantEvents: LongCounter by lazy {
        meter.counterBuilder("homer.ha.events").setUnit("{event}")
            .setDescription("Events received from Home Assistant").build()
    }

    private val showerDuration by lazy { durations("homer.shower.duration", "Duration of detected showers") }
    private val waterHeaterRunDuration by lazy {
        durations("homer.water_heater.run.duration", "Duration of each water heater run")
    }

    /** Must run before any instrument is used. */
    fun start() {
        if (System.getenv("OTEL_EXPORTER_OTLP_ENDPOINT").isNullOrBlank()) return
        AutoConfiguredOpenTelemetrySdk.builder().setResultAsGlobal().build()
    }

    /** Counts an event that [automation] evaluated. */
    fun automationEvent(automation: String): Unit =
        automationEvents.add(1, Attributes.of(stringKey("automation"), automation))

    fun recordShower(duration: Duration, room: String): Unit =
        showerDuration.record(duration.toDouble(DurationUnit.SECONDS), Attributes.of(stringKey("room"), room))

    fun recordWaterHeaterRun(duration: Duration): Unit =
        waterHeaterRunDuration.record(duration.toDouble(DurationUnit.SECONDS))

    private fun durations(name: String, description: String): DoubleHistogram =
        meter.histogramBuilder(name).setUnit("s").setDescription(description)
            .setExplicitBucketBoundariesAdvice(
                listOf(60.0, 120.0, 180.0, 300.0, 420.0, 600.0, 900.0, 1200.0, 1800.0),
            ).build()
}

/** Closes an observable instrument with this app, so that a restarted app does not report twice. */
fun HearthApp.closeOnStop(instrument: AutoCloseable): Unit = onStop { instrument.close() }

/** Records a reading tagged by entity. Unavailable sensors yield no data point instead of a misleading 0. */
fun ObservableDoubleMeasurement.recordFor(entityId: String, value: Double?) {
    if (value != null && !value.isNaN()) record(value, Attributes.of(stringKey("entity_id"), entityId))
}

/** The reading in watts, whether the sensor reports W or kW. */
val NumericSensorEntity.watts: Double?
    get() = value?.let { if (unitOfMeasurement == "kW") it * 1000 else it }
