package io.github.qin_guan.homer.services

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** @property load LTA crowding: SEA seats available, SDA standing available, LSD limited standing. */
data class NextBus(val at: Instant, val load: String?)

data class BusArrivals(val service: String, val stop: String, val next: List<NextBus>)

/** Arrivals of the buses to work and school, from LTA DataMall. [fetch] gets what DataMall says about a stop. */
class BusService(private val fetch: suspend (stop: String) -> DataMallArrivals) {
    constructor(accountKey: String) : this({ stop -> fetchDataMallArrivals(accountKey, stop) })

    private val log = LoggerFactory.getLogger(BusService::class.java)

    /** The latest arrivals of each service in [SERVICES], one service at a time, for as long as it is collected. */
    fun arrivals(): Flow<BusArrivals> = merge(
        *SERVICES.map { (service, stop) ->
            // DataMall itself updates every 20 seconds.
            polling(20.seconds, log, "bus arrivals for stop $stop") { fetch(stop) }.map { it.of(service, stop) }
        }.toTypedArray(),
    )

    private fun DataMallArrivals.of(service: String, stop: String): BusArrivals {
        val buses = services.find { it.serviceNo == service }?.run { listOfNotNull(nextBus, nextBus2, nextBus3) }
        val next = buses.orEmpty().mapNotNull { bus ->
            // DataMall sends "" when there is no next bus.
            Instant.parseOrNull(bus.estimatedArrival)?.let { NextBus(it, bus.load.ifEmpty { null }) }
        }
        return BusArrivals(service, stop, next)
    }

    companion object {
        /** Services and the stop to catch them at, in the order they are shown. */
        val SERVICES = listOf("74" to "53139", "54" to "53131")
    }
}

@Serializable
data class DataMallArrivals(@SerialName("Services") val services: List<Service> = emptyList()) {
    @Serializable
    data class Service(
        @SerialName("ServiceNo") val serviceNo: String,
        @SerialName("NextBus") val nextBus: Bus? = null,
        @SerialName("NextBus2") val nextBus2: Bus? = null,
        @SerialName("NextBus3") val nextBus3: Bus? = null,
    )

    @Serializable
    data class Bus(
        @SerialName("EstimatedArrival") val estimatedArrival: String = "",
        @SerialName("Load") val load: String = "",
    )
}

private suspend fun fetchDataMallArrivals(accountKey: String, stop: String): DataMallArrivals = apiJson.decodeFromString(
    httpGet(
        "https://datamall2.mytransport.sg/ltaodataservice/v3/BusArrival?BusStopCode=$stop",
        mapOf("AccountKey" to accountKey),
    ),
)
