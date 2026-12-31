package io.github.qin_guan.homer

import io.github.qin_guan.hearth.app.HearthApp
import io.github.qin_guan.homer.codegen.NumericSensorEntity
import io.opentelemetry.api.OpenTelemetry
import io.opentelemetry.api.common.AttributeKey.stringKey
import io.opentelemetry.api.common.Attributes
import io.opentelemetry.api.metrics.DoubleHistogram
import io.opentelemetry.api.metrics.LongCounter
import io.opentelemetry.api.metrics.Meter
import io.opentelemetry.api.metrics.ObservableDoubleMeasurement
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender
import io.opentelemetry.instrumentation.runtimetelemetry.RuntimeTelemetry
import io.opentelemetry.sdk.autoconfigure.AutoConfiguredOpenTelemetrySdk
import io.opentelemetry.sdk.trace.data.DelegatingSpanData
import io.opentelemetry.sdk.trace.data.SpanData
import io.opentelemetry.sdk.trace.export.SpanExporter
import kotlin.time.Duration
import kotlin.time.DurationUnit

/**
 * Home-level instruments, tagged by room or automation. They are no-ops until [start] finds an OTLP endpoint.
 * Observable instruments belong to the app that creates them: close them with [HearthApp.closeOnStop].
 */
object Metrics {
    internal var telemetry: OpenTelemetry? = null
        private set

    val meter: Meter by lazy { (telemetry ?: OpenTelemetry.noop()).getMeter("Homer") }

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
        val sdk = AutoConfiguredOpenTelemetrySdk.builder()
            .addPropertiesSupplier { mapOf("otel.service.name" to "Homer", "otel.logs.exporter" to "none") }
            .addPropertiesCustomizer { config ->
                buildMap {
                    // HTTP exemplars retain raw query parameters even after span sanitization.
                    put("otel.metrics.exemplar.filter", "always_off")
                    val endpoint = config.getString("otel.exporter.otlp.endpoint")
                    if (endpoint?.trimEnd('/') in setOf("https://otlp.nr-data.net", "https://otlp.eu01.nr-data.net")) {
                        fun default(key: String, value: String) {
                            if (config.getString(key) == null) put(key, value)
                        }
                        default("otel.exporter.otlp.protocol", "http/protobuf")
                        default("otel.exporter.otlp.compression", "gzip")
                        default("otel.exporter.otlp.metrics.temporality.preference", "delta")
                        default("otel.exporter.otlp.metrics.default.histogram.aggregation", "base2_exponential_bucket_histogram")
                        default("otel.attribute.value.length.limit", "4095")
                    }
                    for (signal in listOf("traces", "metrics", "logs")) {
                        if (endpoint.isNullOrBlank() && config.getString("otel.exporter.otlp.$signal.endpoint").isNullOrBlank()) {
                            put("otel.$signal.exporter", "none")
                        }
                    }
                }
            }
            .addSpanExporterCustomizer { exporter, _ -> DashboardExporter(exporter) }
            .build().openTelemetrySdk
        OpenTelemetryAppender.install(sdk)
        telemetry = sdk
        RuntimeTelemetry.create(sdk)
    }

    /** Counts an event that [automation] evaluated. */
    fun automationEvent(automation: String): Unit = automationEvents.add(1, Attributes.of(stringKey("automation"), automation))

    fun recordShower(duration: Duration, room: String): Unit = showerDuration.record(duration.toDouble(DurationUnit.SECONDS), Attributes.of(stringKey("room"), room))

    fun recordWaterHeaterRun(duration: Duration): Unit = waterHeaterRunDuration.record(duration.toDouble(DurationUnit.SECONDS))

    private fun durations(name: String, description: String): DoubleHistogram = meter.histogramBuilder(name).setUnit("s").setDescription(description)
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

// The dashboard is authenticated by a query parameter. Never export it, including in exception messages.
private class DashboardExporter(private val delegate: SpanExporter) : SpanExporter by delegate {
    override fun export(spans: Collection<SpanData>) = delegate.export(
        spans.map { span ->
            object : DelegatingSpanData(span) {
                override fun getAttributes() = span.attributes.toBuilder()
                    .remove(stringKey("url.query"))
                    .remove(stringKey("url.full"))
                    .remove(stringKey("http.target"))
                    .remove(stringKey("http.url"))
                    .build()

                override fun getEvents() = span.events.filterNot { it.name == "exception" }
                override fun getStatus() = io.opentelemetry.sdk.trace.data.StatusData.create(span.status.statusCode, "")
            }
        },
    )
}
