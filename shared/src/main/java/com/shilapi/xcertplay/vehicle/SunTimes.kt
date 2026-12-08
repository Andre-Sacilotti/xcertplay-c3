package com.shilapi.xcertplay.vehicle

import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan

/**
 * Sunrise and sunset from position and time, for switching the UI to night mode without a light
 * sensor. NOAA's solar position algorithm (the one behind its sunrise/sunset calculator), with
 * the standard 90.833° zenith: refraction and the sun's radius. Good to about a minute at
 * latitudes where the sun rises and sets every day.
 */
object SunTimes {
    private const val DAY_MILLIS = 86_400_000L
    private const val ZENITH_DEGREES = 90.833

    /** Julian day of the Unix epoch. */
    private const val EPOCH_JULIAN_DAY = 2_440_587.5
    private const val J2000_JULIAN_DAY = 2_451_545.0

    /**
     * UTC millis of sunrise and sunset on the local solar day containing [atMillis] (the day as a
     * sundial at [longitude] counts it, so 23:30 and 00:30 local land on the expected dates).
     * Null when the sun stays up or down all day.
     */
    fun sunriseSunset(latitude: Double, longitude: Double, atMillis: Long): Pair<Long, Long>? =
        (solarDay(latitude, longitude, atMillis) as? Day.Normal)?.let { it.sunrise to it.sunset }

    /**
     * Night before sunrise − [offsetMinutes] and after sunset + [offsetMinutes]: a positive
     * offset starts the night later and ends it earlier. Polar night counts as night, polar day as day.
     */
    fun isNight(latitude: Double, longitude: Double, atMillis: Long, offsetMinutes: Int = 0): Boolean =
        when (val day = solarDay(latitude, longitude, atMillis)) {
            Day.PolarDay -> false
            Day.PolarNight -> true
            is Day.Normal -> {
                val offset = offsetMinutes * 60_000L
                atMillis < day.sunrise - offset || atMillis > day.sunset + offset
            }
        }

    private sealed interface Day {
        class Normal(val sunrise: Long, val sunset: Long) : Day
        object PolarDay : Day
        object PolarNight : Day
    }

    private fun solarDay(latitude: Double, longitude: Double, atMillis: Long): Day {
        // Local mean solar time runs 4 minutes per degree east of Greenwich.
        val localDay = Math.floorDiv(atMillis + (longitude / 360 * DAY_MILLIS).roundToLong(), DAY_MILLIS)
        val midnightUtc = localDay * DAY_MILLIS
        val noonGuess = midnightUtc + DAY_MILLIS / 2 - (longitude / 360 * DAY_MILLIS).roundToLong()
        val noon = position(noonGuess)
        val hourAngle = hourAngle(latitude, noon.declination)
        if (hourAngle.isNaN()) return if (noonAltitudeAboveHorizon(latitude, noon.declination)) Day.PolarDay else Day.PolarNight
        // Refine each event with the sun's position at that time; once is enough for a minute.
        val sunrise = event(latitude, longitude, midnightUtc, noonGuess - minutes(4 * hourAngle), rising = true)
        val sunset = event(latitude, longitude, midnightUtc, noonGuess + minutes(4 * hourAngle), rising = false)
        if (sunrise == null || sunset == null) return if (noonAltitudeAboveHorizon(latitude, noon.declination)) Day.PolarDay else Day.PolarNight
        return Day.Normal(sunrise, sunset)
    }

    private fun event(latitude: Double, longitude: Double, midnightUtc: Long, guess: Long, rising: Boolean): Long? {
        val sun = position(guess)
        val hourAngle = hourAngle(latitude, sun.declination)
        if (hourAngle.isNaN()) return null
        val minutesUtc = 720 - 4 * longitude - sun.equationOfTimeMinutes + (if (rising) -4 else 4) * hourAngle
        return midnightUtc + minutes(minutesUtc)
    }

    private class Position(val declination: Double, val equationOfTimeMinutes: Double)

    /** Declination (degrees) and equation of time at [atMillis], NOAA's low-precision series. */
    private fun position(atMillis: Long): Position {
        val julianDay = atMillis.toDouble() / DAY_MILLIS + EPOCH_JULIAN_DAY
        val t = (julianDay - J2000_JULIAN_DAY) / 36_525
        val meanLongitude = normalize(280.46646 + t * (36_000.76983 + t * 0.0003032))
        val meanAnomaly = 357.52911 + t * (35_999.05029 - 0.0001537 * t)
        val eccentricity = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        val m = Math.toRadians(meanAnomaly)
        val center = sin(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sin(2 * m) * (0.019993 - 0.000101 * t) + sin(3 * m) * 0.000289
        val omega = Math.toRadians(125.04 - 1_934.136 * t)
        val apparentLongitude = Math.toRadians(meanLongitude + center - 0.00569 - 0.00478 * sin(omega))
        val meanObliquity = 23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60
        val obliquity = Math.toRadians(meanObliquity + 0.00256 * cos(omega))
        val declination = Math.toDegrees(asin(sin(obliquity) * sin(apparentLongitude)))
        val y = tan(obliquity / 2).let { it * it }
        val l0 = Math.toRadians(meanLongitude)
        val equation = y * sin(2 * l0) - 2 * eccentricity * sin(m) + 4 * eccentricity * y * sin(m) * cos(2 * l0) -
            0.5 * y * y * sin(4 * l0) - 1.25 * eccentricity * eccentricity * sin(2 * m)
        return Position(declination, 4 * Math.toDegrees(equation))
    }

    /** Degrees from noon to the sun crossing the horizon; NaN when it never does that day. */
    private fun hourAngle(latitude: Double, declination: Double): Double {
        val lat = Math.toRadians(latitude)
        val dec = Math.toRadians(declination)
        val cosine = cos(Math.toRadians(ZENITH_DEGREES)) / (cos(lat) * cos(dec)) - tan(lat) * tan(dec)
        if (cosine < -1 || cosine > 1) return Double.NaN
        return Math.toDegrees(acos(cosine))
    }

    private fun noonAltitudeAboveHorizon(latitude: Double, declination: Double): Boolean =
        90 - kotlin.math.abs(latitude - declination) > 90 - ZENITH_DEGREES

    private fun normalize(degrees: Double): Double = degrees - 360 * floor(degrees / 360)

    private fun minutes(value: Double): Long = (value * 60_000).roundToLong()
}
