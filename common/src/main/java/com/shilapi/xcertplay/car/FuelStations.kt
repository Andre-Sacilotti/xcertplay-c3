package com.shilapi.xcertplay.car

import android.content.Context
import java.util.zip.GZIPInputStream
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Brazil's fuel stations from OpenStreetMap (`amenity=fuel` nodes, ways and relations, ODbL),
 * shipped as `assets/fuel_stations_br.tsv.gz`: one `lat×1e5 <TAB> lon×1e5 <TAB> name or brand`
 * line per station, about 28 000 of them in 300 kB. Loaded once on a background thread and
 * indexed in cells of 0.01° (about 1.1 km), so a lookup only looks at the 9 cells around a point.
 *
 * Rebuild the asset with a country-level Overpass query (no position or other personal data in
 * the request), e.g.
 * `[out:csv(::type,::lat,::lon,name,brand;false;"\t")];area["ISO3166-1"="BR"][admin_level=2]->.br;nwr["amenity"="fuel"](area.br);out center;`
 */
class FuelStations private constructor(
    private val lat: IntArray,
    private val lon: IntArray,
    private val names: String,
    private val nameStart: IntArray,
    private val cells: HashMap<Long, IntArray>,
) {
    /** A station and how far it is from the point asked about. Unnamed stations have an empty [name]. */
    data class Station(val name: String, val lat: Double, val lon: Double, val distanceMeters: Double)

    val size: Int get() = lat.size

    /** The closest station within [maxMeters] of ([latitude], [longitude]), or null. */
    fun nearest(latitude: Double, longitude: Double, maxMeters: Double): Station? {
        val cy = cell(latitude)
        val cx = cell(longitude)
        val metersPerLon = METERS_PER_DEGREE * cos(Math.toRadians(latitude))
        var best = -1
        var bestMeters = maxMeters
        for (dy in -1..1) for (dx in -1..1) {
            val list = cells[key(cy + dy, cx + dx)] ?: continue
            for (i in list) {
                val north = (lat[i] / SCALE - latitude) * METERS_PER_DEGREE
                val east = (lon[i] / SCALE - longitude) * metersPerLon
                val meters = sqrt(north * north + east * east)
                if (meters <= bestMeters) {
                    bestMeters = meters
                    best = i
                }
            }
        }
        if (best < 0) return null
        return Station(name(best), lat[best] / SCALE, lon[best] / SCALE, bestMeters)
    }

    private fun name(i: Int): String = names.substring(nameStart[i], nameStart[i + 1])

    companion object {
        const val ASSET = "fuel_stations_br.tsv.gz"
        private const val SCALE = 1e5
        private const val CELL_DEGREES = 0.01
        private const val METERS_PER_DEGREE = 111_195.0

        @Volatile private var loaded: FuelStations? = null
        @Volatile private var failed = false
        private val lock = Any()

        /** The table when it has been read; null before that or when the asset is missing. Never blocks. */
        fun ifLoaded(): FuelStations? = loaded

        /** Reads the asset once; call off the main thread. Null when it cannot be read. */
        fun load(context: Context, log: (String) -> Unit = {}): FuelStations? {
            loaded?.let { return it }
            if (failed) return null
            synchronized(lock) {
                loaded?.let { return it }
                if (failed) return null
                val result = runCatching { read(context) }
                result.exceptionOrNull()?.let { log("fuel stations: asset unreadable: $it") }
                val table = result.getOrNull()
                if (table == null) failed = true else log("fuel stations: ${table.size} loaded")
                loaded = table
                return table
            }
        }

        /**
         * The build un-gzips a `.gz` asset and drops the suffix (deflated in the APK all the same),
         * so the table is read under its plain name; the `.gz` name only in case a build keeps it.
         */
        private fun read(context: Context): FuelStations {
            val assets = context.applicationContext.assets
            val stream = runCatching { assets.open(ASSET.removeSuffix(".gz")) }.getOrNull()
                ?: GZIPInputStream(assets.open(ASSET))
            return stream.bufferedReader(Charsets.UTF_8).useLines(::parse)
        }

        /** Builds the table from the asset's lines: `lat·1e5 TAB lon·1e5 TAB name`, `#` comments. */
        internal fun parse(lines: Sequence<String>): FuelStations {
            val lats = IntList()
            val lons = IntList()
            val starts = IntList()
            val names = StringBuilder()
            for (line in lines) {
                if (line.isEmpty() || line[0] == '#') continue
                val a = line.indexOf('\t')
                val b = if (a < 0) -1 else line.indexOf('\t', a + 1)
                if (b < 0) continue
                val la = line.substring(0, a).toIntOrNull() ?: continue
                val lo = line.substring(a + 1, b).toIntOrNull() ?: continue
                lats.add(la)
                lons.add(lo)
                starts.add(names.length)
                names.append(line, b + 1, line.length)
            }
            starts.add(names.length)
            val lat = lats.toArray()
            val lon = lons.toArray()
            val grouped = HashMap<Long, IntList>()
            for (i in lat.indices) grouped.getOrPut(key(cell(lat[i] / SCALE), cell(lon[i] / SCALE))) { IntList() }.add(i)
            val cells = HashMap<Long, IntArray>(grouped.size * 2)
            for ((k, v) in grouped) cells[k] = v.toArray()
            return FuelStations(lat, lon, names.toString(), starts.toArray(), cells)
        }

        private fun cell(degrees: Double): Int = floor(degrees / CELL_DEGREES).toInt()

        private fun key(y: Int, x: Int): Long = (y.toLong() shl 32) or (x.toLong() and 0xffffffffL)
    }

    private class IntList {
        private var data = IntArray(16)
        private var count = 0
        fun add(value: Int) {
            if (count == data.size) data = data.copyOf(count * 2)
            data[count++] = value
        }
        fun toArray(): IntArray = data.copyOf(count)
    }
}
