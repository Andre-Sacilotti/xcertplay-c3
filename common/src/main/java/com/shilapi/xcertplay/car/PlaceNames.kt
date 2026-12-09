package com.shilapi.xcertplay.car

import java.io.File
import java.util.Locale

/**
 * The user's own names for places ("Casa", "Trabalho"), kept in `files/places.txt` as
 * `lat<TAB>lon<TAB>name` lines. A name covers [RADIUS_M] around its point. Thread-safe; reads
 * the file once and writes it on every change (a few lines).
 */
class PlaceNames(private val file: File) {
    data class Place(val lat: Double, val lon: Double, val name: String)

    private var loaded: MutableList<Place>? = null

    @Synchronized fun all(): List<Place> = places().toList()

    /** The name of the nearest named place within [RADIUS_M], or null. */
    @Synchronized fun nameNear(lat: Double, lon: Double): String? =
        places().map { it to TrackMath.distanceMeters(lat, lon, it.lat, it.lon) }
            .filter { it.second <= RADIUS_M }
            .minByOrNull { it.second }?.first?.name

    /**
     * Names the place at [lat], [lon]: replaces every name within [RADIUS_M] of it. A blank
     * [name] removes them.
     */
    @Synchronized fun setName(lat: Double, lon: Double, name: String) {
        val places = places()
        places.removeAll { TrackMath.distanceMeters(lat, lon, it.lat, it.lon) <= RADIUS_M }
        val clean = name.replace(Regex("[\\t\\r\\n]+"), " ").trim()
        if (clean.isNotEmpty()) places.add(Place(lat, lon, clean))
        save(places)
    }

    private fun places(): MutableList<Place> = loaded ?: read().also { loaded = it }

    private fun read(): MutableList<Place> {
        val text = runCatching { if (file.isFile) file.readText() else "" }.getOrDefault("")
        return text.lineSequence().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 3) return@mapNotNull null
            val lat = parts[0].toDoubleOrNull() ?: return@mapNotNull null
            val lon = parts[1].toDoubleOrNull() ?: return@mapNotNull null
            parts[2].trim().takeIf { it.isNotEmpty() }?.let { Place(lat, lon, it) }
        }.toMutableList()
    }

    private fun save(places: List<Place>) {
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.path + ".tmp")
            temp.writeText(places.joinToString("") { String.format(Locale.US, "%.6f\t%.6f\t%s\n", it.lat, it.lon, it.name) })
            if (!temp.renameTo(file)) {
                file.delete()
                temp.renameTo(file)
            }
        }
    }

    companion object {
        const val FILE_NAME = "places.txt"
        const val RADIUS_M = 150.0
    }
}
