package com.shilapi.xcertplay.car

import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** A GPS fix of a trip track: [speedKmh] is null when the fix had no speed. */
data class TrackPoint(val atMillis: Long, val lat: Double, val lon: Double, val speedKmh: Double?)

data class LatLon(val lat: Double, val lon: Double)

/**
 * Where a trip began and ended. A name is the user's own ([PlaceNames], "Casa") when one is
 * within ~150 m, else the geocoded neighbourhood, street or town; null while unknown (no network
 * yet: the lookup is retried).
 */
data class TripPlaces(val startName: String?, val endName: String?, val startLatLon: LatLon, val endLatLon: LatLon)

/** Pure helpers for trip tracks: distances, the CSV file format and Douglas–Peucker simplification. */
object TrackMath {
    const val HEADER = "t,lat,lon,speed"
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** Great-circle distance in metres. */
    fun distanceMeters(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = (bLat - aLat) * PI / 180
        val dLon = (bLon - aLon) * PI / 180
        val h = sin(dLat / 2).let { it * it } + cos(aLat * PI / 180) * cos(bLat * PI / 180) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun distanceMeters(a: TrackPoint, b: TrackPoint): Double = distanceMeters(a.lat, a.lon, b.lat, b.lon)

    /** One CSV line, without the newline. */
    fun format(point: TrackPoint): String =
        String.format(Locale.US, "%d,%.6f,%.6f,%s", point.atMillis, point.lat, point.lon, point.speedKmh?.let { "%.1f".format(Locale.US, it) } ?: "")

    fun format(points: List<TrackPoint>): String = buildString {
        append(HEADER).append('\n')
        for (point in points) append(format(point)).append('\n')
    }

    /** Points of a track file; the header, blank and damaged lines are skipped. */
    fun parse(text: String): List<TrackPoint> = text.lineSequence().mapNotNull { line ->
        val parts = line.trim().split(',')
        if (parts.size < 3) return@mapNotNull null
        val at = parts[0].toLongOrNull() ?: return@mapNotNull null
        val lat = parts[1].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
        val lon = parts[2].toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
        TrackPoint(at, lat, lon, parts.getOrNull(3)?.toDoubleOrNull())
    }.toList()

    /**
     * Douglas–Peucker down to at most [maxPoints], keeping the first and the last point. The
     * tolerance starts at [startToleranceM] and doubles until the track fits.
     */
    fun simplify(points: List<TrackPoint>, maxPoints: Int = 200, startToleranceM: Double = 5.0): List<TrackPoint> {
        require(maxPoints >= 2)
        if (points.size <= maxPoints) return points
        var tolerance = startToleranceM
        while (true) {
            val kept = douglasPeucker(points, tolerance)
            if (kept.size <= maxPoints) return kept
            tolerance *= 2
        }
    }

    /** Iterative, so a long straight road cannot overflow the stack. */
    fun douglasPeucker(points: List<TrackPoint>, toleranceM: Double): List<TrackPoint> {
        if (points.size <= 2) return points
        val origin = points.first()
        val metresPerDegLat = PI * EARTH_RADIUS_M / 180
        val metresPerDegLon = metresPerDegLat * cos(origin.lat * PI / 180)
        val x = DoubleArray(points.size) { (points[it].lon - origin.lon) * metresPerDegLon }
        val y = DoubleArray(points.size) { (points[it].lat - origin.lat) * metresPerDegLat }
        val keep = BooleanArray(points.size)
        keep[0] = true
        keep[points.size - 1] = true
        val stack = ArrayDeque<IntArray>()
        stack.addLast(intArrayOf(0, points.size - 1))
        while (stack.isNotEmpty()) {
            val (first, last) = stack.removeLast().let { it[0] to it[1] }
            if (last - first < 2) continue
            var farthest = -1
            var farthestDistance = 0.0
            for (i in first + 1 until last) {
                val d = segmentDistance(x[i], y[i], x[first], y[first], x[last], y[last])
                if (d > farthestDistance) {
                    farthestDistance = d
                    farthest = i
                }
            }
            if (farthest >= 0 && farthestDistance > toleranceM) {
                keep[farthest] = true
                stack.addLast(intArrayOf(first, farthest))
                stack.addLast(intArrayOf(farthest, last))
            }
        }
        return points.filterIndexed { index, _ -> keep[index] }
    }

    private fun segmentDistance(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0.0) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / lengthSquared).coerceIn(0.0, 1.0)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }
}
