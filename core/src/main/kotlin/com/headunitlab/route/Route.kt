package com.headunitlab.route

import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.time.Instant
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.coroutines.coroutineContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

data class RoutePoint(val lat: Double, val lon: Double, val ele: Double? = null, val time: Instant? = null)

/** A position along the route at some instant, as sent to DHU. */
data class RouteFix(
    val lat: Double,
    val lon: Double,
    val altitude: Double?,
    val speedMps: Double,
    val bearingDeg: Double,
    val elapsedSec: Double,
    val fraction: Double,
)

object Gpx {
    /** Reads track points (trkpt), falling back to route points (rtept) and waypoints (wpt). */
    fun parse(xml: String): List<RoutePoint> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            // GPX comes from arbitrary files: no external entities / DTDs.
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
        for (tag in listOf("trkpt", "rtept", "wpt")) {
            val nodes = doc.getElementsByTagName(tag)
            if (nodes.length == 0) continue
            return (0 until nodes.length).mapNotNull { i ->
                val e = nodes.item(i) as Element
                val lat = e.getAttribute("lat").toDoubleOrNull() ?: return@mapNotNull null
                val lon = e.getAttribute("lon").toDoubleOrNull() ?: return@mapNotNull null
                RoutePoint(
                    lat, lon,
                    ele = e.child("ele")?.toDoubleOrNull(),
                    time = e.child("time")?.let { runCatching { Instant.parse(it) }.getOrNull() },
                )
            }
        }
        return emptyList()
    }

    private fun Element.child(name: String): String? {
        val n = getElementsByTagName(name)
        return if (n.length > 0) n.item(0).textContent?.trim() else null
    }
}

object Geo {
    private const val R = 6_371_000.0

    fun distanceM(a: RoutePoint, b: RoutePoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * R * atan2(sqrt(h), sqrt(1 - h))
    }

    fun bearingDeg(a: RoutePoint, b: RoutePoint): Double {
        val φ1 = Math.toRadians(a.lat); val φ2 = Math.toRadians(b.lat)
        val dλ = Math.toRadians(b.lon - a.lon)
        val y = sin(dλ) * cos(φ2)
        val x = cos(φ1) * sin(φ2) - sin(φ1) * cos(φ2) * cos(dλ)
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }
}

/**
 * A route with a time for every point. GPX timestamps are used when every point has one and
 * they increase; otherwise points are spaced at [defaultSpeedKmh].
 */
class RoutePlan private constructor(
    val points: List<RoutePoint>,
    /** Seconds from start for each point. */
    val times: DoubleArray,
) {
    val durationSec: Double get() = times.last()

    /** Position at [t] seconds from start (clamped). */
    fun fixAt(t: Double): RouteFix {
        val tt = t.coerceIn(0.0, durationSec)
        var i = times.indexOfLast { it <= tt }.coerceIn(0, points.size - 2)
        while (i < points.size - 2 && times[i + 1] <= tt && times[i + 1] == times[i]) i++
        val a = points[i]; val b = points[i + 1]
        val segT = (times[i + 1] - times[i]).coerceAtLeast(1e-6)
        val f = ((tt - times[i]) / segT).coerceIn(0.0, 1.0)
        val dist = Geo.distanceM(a, b)
        return RouteFix(
            lat = a.lat + (b.lat - a.lat) * f,
            lon = a.lon + (b.lon - a.lon) * f,
            altitude = if (a.ele != null && b.ele != null) a.ele + (b.ele - a.ele) * f else a.ele ?: b.ele,
            speedMps = if (segT > 1e-3) dist / segT else 0.0,
            bearingDeg = Geo.bearingDeg(a, b),
            elapsedSec = tt,
            fraction = if (durationSec > 0) tt / durationSec else 1.0,
        )
    }

    companion object {
        fun build(points: List<RoutePoint>, defaultSpeedKmh: Double = 50.0): RoutePlan {
            require(points.size >= 2) { "A route needs at least 2 points" }
            val stamped = points.all { it.time != null } &&
                points.zipWithNext().all { (a, b) -> !b.time!!.isBefore(a.time!!) } &&
                points.first().time != points.last().time
            val times = DoubleArray(points.size)
            if (stamped) {
                val t0 = points.first().time!!.toEpochMilli()
                points.forEachIndexed { i, p -> times[i] = (p.time!!.toEpochMilli() - t0) / 1000.0 }
            } else {
                val mps = (defaultSpeedKmh / 3.6).coerceAtLeast(0.1)
                for (i in 1 until points.size) times[i] = times[i - 1] + Geo.distanceM(points[i - 1], points[i]) / mps
            }
            require(times.last() > 0) { "All points of the route are at the same place" }
            return RoutePlan(points, times)
        }
    }
}

object RouteCommands {
    /** DHU console commands for one fix: `location lat long accuracy altitude speed bearing` and `speed`. */
    fun forFix(f: RouteFix): List<String> {
        val alt = f.altitude?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "NAN"
        return listOf(
            "location %.6f %.6f 5 %s %.2f %.1f".format(java.util.Locale.ROOT, f.lat, f.lon, alt, f.speedMps, f.bearingDeg),
            "speed %.2f".format(java.util.Locale.ROOT, f.speedMps),
        )
    }

    /** Emulator console `geo fix <longitude> <latitude> [<altitude>]` — moves the emulated phone's own GPS. */
    fun emulatorGeoFix(f: RouteFix): List<String> =
        listOfNotNull(
            "%.6f".format(java.util.Locale.ROOT, f.lon),
            "%.6f".format(java.util.Locale.ROOT, f.lat),
            f.altitude?.let { "%.1f".format(java.util.Locale.ROOT, it) },
        )
}

/**
 * Plays [plan] in (scaled) real time, calling [send] for each DHU command once per [tickMs].
 * Runs until finished (or forever with [loop]) or until the coroutine is cancelled.
 */
suspend fun playRoute(
    plan: RoutePlan,
    speedFactor: Double = 1.0,
    loop: Boolean = false,
    tickMs: Long = 1000,
    send: suspend (String) -> Unit,
    onProgress: suspend (RouteFix) -> Unit = {},
) {
    do {
        val start = System.nanoTime()
        while (coroutineContext.isActive) {
            val t = (System.nanoTime() - start) / 1e9 * speedFactor
            val fix = plan.fixAt(t)
            RouteCommands.forFix(fix).forEach { send(it) }
            onProgress(fix)
            if (t >= plan.durationSec) break
            delay(tickMs)
        }
        if (loop) delay(tickMs)
    } while (loop && coroutineContext.isActive)
}

fun Double.toKmh(): Double = this * 3.6
fun Double.secondsLong(): Long = roundToLong()
