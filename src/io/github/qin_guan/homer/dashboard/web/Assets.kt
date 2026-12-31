package io.github.qin_guan.homer.dashboard.web

import io.ktor.http.CacheControl
import io.ktor.server.http.content.staticResources
import io.ktor.server.routing.Route
import java.security.MessageDigest

/** The dashboard's scripts, styles and icons, in `resources/dashboard`. */
internal object Assets {
    private const val PACKAGE = "dashboard"
    private const val PATH = "/assets"
    private val VERSIONED = listOf(
        "home.css",
        "dashboard.js",
        "vendor/fontawesome.min.css",
        "vendor/solid.min.css",
        "vendor/idiomorph.min.js",
    )

    /** Changes whenever any of the assets does, for browsers to tell that they are out of date. */
    val version: String by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
        for (name in VERSIONED) {
            val resource = checkNotNull(javaClass.getResourceAsStream("/$PACKAGE/$name")) { "Missing asset $name" }
            digest.update(resource.use { it.readBytes() })
        }
        digest.digest().take(6).toByteArray().toHexString()
    }

    /** The version makes it a new URL after an update, so browsers can keep the old one forever. */
    fun url(name: String): String = "$PATH/$name?v=$version"

    fun Route.assets() = staticResources(PATH, PACKAGE) {
        cacheControl { listOf(CacheControl.MaxAge(maxAgeSeconds = 365 * 24 * 60 * 60, visibility = CacheControl.Visibility.Public)) }
    }
}
