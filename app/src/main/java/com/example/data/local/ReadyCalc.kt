package com.example.data.local

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Field calculators ported from the Hub's shared/calculators.mjs so the phone gives the same numbers offline.
 * Lengths in meters, volumes in liters, temperatures in °C unless a name says otherwise.
 */
object ReadyCalc {
    const val L_PER_GAL = 3.785411784
    const val M_PER_FT = 0.3048
    const val C_LIGHT = 299.792458 // m·MHz

    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI
    private fun atanh(x: Double) = 0.5 * ln((1 + x) / (1 - x))
    private fun asinh(x: Double) = ln(x + sqrt(x * x + 1))

    // ---------------------------------------------------------------- food & water

    data class Ration(
        val kcalPerDay: Int,
        val foodDays: Double?,
        val waterLPerDay: Double,
        val waterDays: Double?,
        val extraFoodDays: Double,
        val warnings: List<String>
    )

    /** How long food and water last when rationed (ration_pct of normal calories; water not rationed by default). */
    fun ration(haveKcal: Double, kcalPerDay: Double, rationPct: Double, haveWaterL: Double, waterLPerDay: Double, waterPct: Double = 100.0, people: Int = 1): Ration {
        val kcal = kcalPerDay * rationPct / 100.0
        val water = waterLPerDay * waterPct / 100.0
        val perPerson = if (people > 0) kcal / people else kcal
        val warnings = buildList {
            if (rationPct < 100 && perPerson < 1200) add("Under about 1,200 kcal a day per adult you lose strength and focus quickly; keep this short and eat more when working hard.")
            if (waterPct < 100) add("Do not ration drinking water: drink what you need today and look for more tomorrow. Cut washing and cooking water first.")
        }
        return Ration(
            kcalPerDay = kcal.roundToInt(),
            foodDays = if (kcal > 0) haveKcal / kcal else null,
            waterLPerDay = water,
            waterDays = if (water > 0) haveWaterL / water else null,
            extraFoodDays = if (kcal > 0 && rationPct < 100 && kcalPerDay > 0) haveKcal / kcal - haveKcal / kcalPerDay else 0.0,
            warnings = warnings
        )
    }

    /** Rain collected from a roof: area × rainfall × runoff efficiency. Returns liters. */
    fun rainwaterLiters(areaM2: Double, rainMm: Double, efficiency: Double): Double = areaM2 * rainMm * efficiency

    // ---------------------------------------------------------------- vehicles

    data class Range(val liters: Double, val km: Int, val miles: Int)

    fun vehicleRange(tankL: Double, fuelPct: Double, lPer100Km: Double, extraL: Double, reservePct: Double = 10.0): Range? {
        if (lPer100Km <= 0) return null
        val liters = tankL * fuelPct / 100.0 + extraL
        val km = liters / lPer100Km * 100.0 * (1 - reservePct / 100.0)
        return Range(liters, km.roundToInt(), (km / 1.609344).roundToInt())
    }

    // ---------------------------------------------------------------- sun & moon

    private const val JD_UNIX = 2440587.5
    private fun toJd(ms: Long) = ms / 86400000.0 + JD_UNIX
    private fun fromJd(jd: Double): Long = ((jd - JD_UNIX) * 86400000.0).toLong()

    data class SunTimes(
        val solarNoon: Long,
        val sunrise: Long?,
        val sunset: Long?,
        val daylightHours: Double,
        val polar: String?,
        val civilDawn: Long?,
        val civilDusk: Long?
    )

    /** Sunrise, sunset, solar noon and civil twilight (sunrise equation, about a minute of accuracy). Times in epoch ms. */
    fun sunTimes(lat: Double, lon: Double, year: Int, month: Int, day: Int): SunTimes {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(year, month - 1, day, 12, 0, 0) }
        val n = Math.round(toJd(cal.timeInMillis) - 2451545.0 + 0.0008).toDouble()
        val js = n - lon / 360.0
        val m = (357.5291 + 0.98560028 * js) % 360
        val c = 1.9148 * sin(rad(m)) + 0.02 * sin(rad(2 * m)) + 0.0003 * sin(rad(3 * m))
        val lambda = (m + c + 180 + 102.9372) % 360
        val jt = 2451545.0 + js + 0.0053 * sin(rad(m)) - 0.0069 * sin(rad(2 * lambda))
        val delta = asin(sin(rad(lambda)) * sin(rad(23.4397)))
        fun at(h0: Double): Triple<Long?, Long?, Any> {
            val cc = (sin(rad(h0)) - sin(rad(lat)) * sin(delta)) / (cos(rad(lat)) * cos(delta))
            if (cc > 1) return Triple(null, null, "down")
            if (cc < -1) return Triple(null, null, "up")
            val w = deg(acos(cc))
            return Triple(fromJd(jt - w / 360), fromJd(jt + w / 360), 2 * w / 15)
        }
        val sun = at(-0.833)
        val civil = at(-6.0)
        val hours = when (val x = sun.third) { is Double -> x; "up" -> 24.0; else -> 0.0 }
        return SunTimes(fromJd(jt), sun.first, sun.second, hours, sun.third as? String, civil.first, civil.second)
    }

    const val SYNODIC = 29.530588853

    data class MoonPhase(val ageDays: Double, val illuminationPct: Int, val phase: String, val daysToFull: Double, val daysToNew: Double)

    fun moonPhase(epochMs: Long): MoonPhase {
        val age = (((toJd(epochMs) - 2451550.1) % SYNODIC) + SYNODIC) % SYNODIC
        val illum = (1 - cos(2 * PI * age / SYNODIC)) / 2
        val names = listOf("New moon", "Waxing crescent", "First quarter", "Waxing gibbous", "Full moon", "Waning gibbous", "Last quarter", "Waning crescent")
        val i = floor(age / SYNODIC * 8 + 0.5).toInt() % 8
        val toFull = ((SYNODIC / 2 - age) % SYNODIC + SYNODIC) % SYNODIC
        return MoonPhase(age, (illum * 100).roundToInt(), names[i], toFull, SYNODIC - age)
    }

    // ---------------------------------------------------------------- coordinates (WGS-84)

    private const val WGS_A = 6378137.0
    private const val WGS_F = 1 / 298.257223563
    private const val K0 = 0.9996
    private val E = sqrt(WGS_F * (2 - WGS_F))
    private val N_ = WGS_F / (2 - WGS_F)
    private val n2 = N_.pow(2); private val n3 = N_.pow(3); private val n4 = N_.pow(4); private val n5 = N_.pow(5); private val n6 = N_.pow(6)
    private val A_ = WGS_A / (1 + N_) * (1 + n2 / 4 + n4 / 64 + n6 / 256)
    private val ALPHA = doubleArrayOf(
        0.0,
        N_ / 2 - 2.0 / 3 * n2 + 5.0 / 16 * n3 + 41.0 / 180 * n4 - 127.0 / 288 * n5 + 7891.0 / 37800 * n6,
        13.0 / 48 * n2 - 3.0 / 5 * n3 + 557.0 / 1440 * n4 + 281.0 / 630 * n5 - 1983433.0 / 1935360 * n6,
        61.0 / 240 * n3 - 103.0 / 140 * n4 + 15061.0 / 26880 * n5 + 167603.0 / 181440 * n6,
        49561.0 / 161280 * n4 - 179.0 / 168 * n5 + 6601661.0 / 7257600 * n6,
        34729.0 / 80640 * n5 - 3418889.0 / 1995840 * n6,
        212378941.0 / 319334400 * n6
    )
    private val BETA = doubleArrayOf(
        0.0,
        N_ / 2 - 2.0 / 3 * n2 + 37.0 / 96 * n3 - 1.0 / 360 * n4 - 81.0 / 512 * n5 + 96199.0 / 604800 * n6,
        1.0 / 48 * n2 + 1.0 / 15 * n3 - 437.0 / 1440 * n4 + 46.0 / 105 * n5 - 1118711.0 / 3870720 * n6,
        17.0 / 480 * n3 - 37.0 / 840 * n4 - 209.0 / 4480 * n5 + 5569.0 / 90720 * n6,
        4397.0 / 161280 * n4 - 11.0 / 504 * n5 - 830251.0 / 7257600 * n6,
        4583.0 / 161280 * n5 - 108847.0 / 3991680 * n6,
        20648693.0 / 638668800 * n6
    )

    data class Utm(val zone: Int, val hemisphere: Char, val band: Char, val easting: Double, val northing: Double) {
        override fun toString() = "$zone$band ${easting.roundToInt()}E ${northing.roundToInt()}N"
    }

    private fun utmZone(lat: Double, lon: Double): Int {
        var zone = floor((lon + 180) / 6).toInt() + 1
        if (zone > 60) zone = 60
        if (lat >= 56 && lat < 64 && lon >= 3 && lon < 12) zone = 32
        if (lat >= 72 && lat < 84) {
            zone = when {
                lon >= 0 && lon < 9 -> 31; lon >= 9 && lon < 21 -> 33; lon >= 21 && lon < 33 -> 35; lon >= 33 && lon < 42 -> 37; else -> zone
            }
        }
        return zone
    }

    private const val BANDS = "CDEFGHJKLMNPQRSTUVWXX"
    private fun latBand(lat: Double) = BANDS[max(0, min(20, floor(lat / 8 + 10).toInt()))]
    private val E100K = listOf("ABCDEFGH", "JKLMNPQR", "STUVWXYZ")
    private val N100K = listOf("ABCDEFGHJKLMNPQRSTUV", "FGHJKLMNPQRSTUVABCDE")

    fun toUtm(lat: Double, lon: Double, forceZone: Int? = null): Utm {
        require(lat in -80.0..84.0) { "UTM covers latitudes 80°S to 84°N" }
        val zone = forceZone ?: utmZone(lat, lon)
        val l0 = rad((zone - 1) * 6.0 - 180 + 3)
        val phi = rad(lat)
        val lam = rad(lon) - l0
        val tau = tan(phi)
        val sigma = sinh(E * atanh(E * tau / sqrt(1 + tau * tau)))
        val taup = tau * sqrt(1 + sigma * sigma) - sigma * sqrt(1 + tau * tau)
        val xip = atan2(taup, cos(lam))
        val etap = asinh(sin(lam) / sqrt(taup * taup + cos(lam).pow(2)))
        var xi = xip
        var eta = etap
        for (j in 1..6) {
            xi += ALPHA[j] * sin(2 * j * xip) * cosh(2 * j * etap)
            eta += ALPHA[j] * cos(2 * j * xip) * sinh(2 * j * etap)
        }
        val easting = K0 * A_ * eta + 500000
        var northing = K0 * A_ * xi
        if (lat < 0) northing += 10000000
        return Utm(zone, if (lat < 0) 'S' else 'N', latBand(lat), easting, northing)
    }

    fun fromUtm(zone: Int, hemisphere: Char, easting: Double, northing: Double): Pair<Double, Double> {
        val x = easting - 500000
        val y = if (hemisphere.uppercaseChar() == 'S') northing - 10000000 else northing
        val eta = x / (K0 * A_)
        val xi = y / (K0 * A_)
        var xip = xi
        var etap = eta
        for (j in 1..6) {
            xip -= BETA[j] * sin(2 * j * xi) * cosh(2 * j * eta)
            etap -= BETA[j] * cos(2 * j * xi) * sinh(2 * j * eta)
        }
        val sh = sinh(etap)
        val sxi = sin(xip)
        val cxi = cos(xip)
        val taup = sxi / sqrt(sh * sh + cxi * cxi)
        var tau = taup
        repeat(20) {
            val sigma = sinh(E * atanh(E * tau / sqrt(1 + tau * tau)))
            val taui = tau * sqrt(1 + sigma * sigma) - sigma * sqrt(1 + tau * tau)
            val d = (taup - taui) / sqrt(1 + taui * taui) * ((1 + (1 - E * E) * tau * tau) / ((1 - E * E) * sqrt(1 + tau * tau)))
            tau += d
            if (abs(d) < 1e-12) return@repeat
        }
        val l0 = rad((zone - 1) * 6.0 - 180 + 3)
        return deg(atan(tau)) to deg(atan2(sh, cxi) + l0)
    }

    /** Latitude/longitude to an MGRS grid reference (digits 1–5 per axis; 5 = 1 m). */
    fun toMgrs(lat: Double, lon: Double, digits: Int = 5): String {
        val u = toUtm(lat, lon)
        val col = floor(u.easting / 100000).toInt()
        val row = floor(u.northing / 100000).toInt() % 20
        val sq = "${E100K[(u.zone - 1) % 3][col - 1]}${N100K[(u.zone - 1) % 2][row]}"
        val p = digits.coerceIn(1, 5)
        fun cut(v: Double) = floor((v % 100000) / 10.0.pow(5 - p)).toLong().toString().padStart(p, '0')
        return "${u.zone}${u.band} $sq ${cut(u.easting)} ${cut(u.northing)}"
    }

    /** MGRS reference (e.g. "18T WL 80654 06348") to latitude/longitude (south-west corner of the cell). */
    fun fromMgrs(mgrs: String): Pair<Double, Double> {
        val s = mgrs.uppercase().replace(Regex("\\s+"), "")
        val m = Regex("^(\\d{1,2})([C-HJ-NP-X])([A-HJ-NP-Z])([A-HJ-NP-V])(\\d*)$").find(s)
        require(m != null && m.groupValues[5].length % 2 == 0) { "Not an MGRS reference, e.g. 18T WL 80654 06348" }
        val g = m!!.groupValues
        val zone = g[1].toInt()
        val band = g[2][0]
        val half = g[5].length / 2
        val scale = 10.0.pow(5 - half)
        val e100 = E100K[(zone - 1) % 3].indexOf(g[3][0]) + 1
        val n100 = N100K[(zone - 1) % 2].indexOf(g[4][0])
        require(e100 >= 1 && n100 >= 0) { "Unknown 100 km square letters for this zone" }
        val easting = e100 * 100000.0 + if (half > 0) g[5].substring(0, half).toDouble() * scale else 0.0
        var northing = n100 * 100000.0 + if (half > 0) g[5].substring(half).toDouble() * scale else 0.0
        val bandLat = (BANDS.indexOf(band) - 10) * 8.0
        val south = bandLat < 0
        val bandN = floor(toUtm(bandLat, (zone - 1) * 6.0 - 180 + 3, zone).northing / 100000) * 100000
        while (northing < bandN) northing += 2000000
        return fromUtm(zone, if (south) 'S' else 'N', easting, northing)
    }

    /**
     * A position typed as lat/lon (any common form) or an MGRS reference; null when the text is neither,
     * such as an address.
     */
    fun parsePosition(text: String): Pair<Double, Double>? {
        val t = text.trim()
        if (t.isEmpty()) return null
        if (Regex("^\\d{1,2}[C-HJ-NP-X]\\s*[A-HJ-NP-Z][A-HJ-NP-V][\\d\\s]*$", RegexOption.IGNORE_CASE).matches(t)) return runCatching { fromMgrs(t) }.getOrNull()
        if (Regex("^[\\d\\s.,;°'\"′″’”+\\-NSEWnsew]+$").matches(t) && t.any { it.isDigit() }) return runCatching { parseLatLon(t.replace(';', ',')) }.getOrNull()
        return null
    }

    /** Parse "45.5, -73.6", "45°30'N 73°36'W" and similar into decimal degrees. */
    fun parseLatLon(text: String): Pair<Double, Double> {
        val err = "Enter latitude and longitude, e.g. 45.5017, -73.5673"
        val s = text.trim().uppercase().replace(Regex("[′’]"), "'").replace(Regex("[″”]"), "\"")
        val numRe = Regex("-?\\d+(?:\\.\\d+)?")
        val parts: List<String> = when {
            s.contains(',') -> s.split(',')
            Regex("[NS]").containsMatchIn(s) && Regex("[EW]").containsMatchIn(s) -> {
                val ew = s.indexOfFirst { it == 'E' || it == 'W' }
                val ns = s.indexOfFirst { it == 'N' || it == 'S' }
                if (Regex("^\\s*[NS]").containsMatchIn(s)) listOf(s.substring(0, ew), s.substring(ew))
                else listOf(s.substring(0, ns + 1), s.substring(ns + 1))
            }
            else -> {
                val nums = numRe.findAll(s).map { it.value }.toList()
                require(nums.size % 2 == 0 && nums.size in 2..6) { err }
                val h = nums.size / 2
                listOf(nums.take(h).joinToString(" "), nums.drop(h).joinToString(" "))
            }
        }
        require(parts.size == 2) { err }
        fun one(p: String): Double {
            val hemi = Regex("[NSEW]").find(p)?.value ?: ""
            val nums = numRe.findAll(p).map { it.value.toDouble() }.toList()
            require(nums.size in 1..3) { err }
            var v = abs(nums[0]) + (nums.getOrNull(1) ?: 0.0) / 60 + (nums.getOrNull(2) ?: 0.0) / 3600
            if (nums[0] < 0 || p.trimStart().startsWith("-") || hemi == "S" || hemi == "W") v = -v
            return v
        }
        val lat = one(parts[0])
        val lon = one(parts[1])
        require(abs(lat) <= 90 && abs(lon) <= 180) { "Latitude must be within ±90 and longitude within ±180" }
        return lat to lon
    }

    private const val R_EARTH = 6371008.8

    /** Great-circle distance (km) and initial true bearing (degrees). */
    fun distanceBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Pair<Double, Double> {
        val p1 = rad(lat1)
        val p2 = rad(lat2)
        val dp = p2 - p1
        val dl = rad(lon2 - lon1)
        val a = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        val d = 2 * R_EARTH * asin(min(1.0, sqrt(a)))
        val t = atan2(sin(dl) * cos(p2), cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl))
        return d / 1000 to (deg(t) + 360) % 360
    }

    /** True → magnetic (declination east-positive): magnetic = true − declination. */
    fun magneticFromTrue(bearing: Double, declination: Double) = (((bearing - declination) % 360) + 360) % 360
    fun trueFromMagnetic(bearing: Double, declination: Double) = (((bearing + declination) % 360) + 360) % 360

    // ---------------------------------------------------------------- antennas

    val ANTENNA_TYPES = linkedMapOf(
        "dipole" to "Half-wave dipole",
        "ground_plane" to "Quarter-wave ground plane",
        "j_pole" to "J-pole",
        "efhw" to "End-fed half-wave"
    )

    data class AntennaPart(val name: String, val meters: Double, val note: String = "")
    data class Antenna(val wavelengthM: Double, val parts: List<AntennaPart>, val notes: List<String>)

    fun antenna(mhz: Double, type: String, k: Double = 0.95, vf: Double = 0.95): Antenna {
        require(mhz > 0.1 && mhz <= 3000) { "Frequency must be between 0.1 and 3000 MHz" }
        val l = C_LIGHT / mhz
        return when (type) {
            "dipole" -> {
                val total = l / 2 * k
                Antenna(l, listOf(
                    AntennaPart("Total length (tip to tip)", total),
                    AntennaPart("Each leg (cut 2)", total / 2, "From the center insulator to the tip")
                ), listOf(
                    "Feed with 50 Ω coax at the center; a 1:1 choke (6–8 turns of coax) at the feed point keeps the coax from radiating.",
                    "As an inverted V (ends down at 90–120°) it may need to be about 2–3 % shorter."
                ))
            }
            "ground_plane" -> Antenna(l, listOf(
                AntennaPart("Vertical element", l / 4 * k),
                AntennaPart("Radials (3–4, each)", l / 4, "About 5 % longer than the vertical")
            ), listOf(
                "Bend the radials down about 45° to bring the feed point from about 36 Ω up to about 50 Ω.",
                "Center conductor to the vertical; shield to all radials."
            ))
            "j_pole" -> {
                val half = l / 2 * k
                val stub = l / 4 * vf
                Antenna(l, listOf(
                    AntennaPart("Long element (radiator + stub)", half + stub),
                    AntennaPart("Short element (matching stub)", stub),
                    AntennaPart("Radiator above the stub", half),
                    AntennaPart("Spacing between the elements", min(0.05, max(0.012, l * 0.02)), "Center to center; not critical"),
                    AntennaPart("Feed point above the shorted bottom", stub * 0.12, "Move it up or down for the lowest SWR")
                ), listOf(
                    "The elements are joined (shorted) at the bottom. Center conductor to the long element, shield to the short one.",
                    "Stub velocity factor: 0.95 copper pipe, 0.82 for 300 Ω twin-lead, 0.91 for 450 Ω window line."
                ))
            }
            else -> Antenna(l, listOf(
                AntennaPart("Radiating wire", l / 2 * k),
                AntennaPart("Counterpoise (optional)", l * 0.05, "Short wire on the transformer ground")
            ), listOf(
                "Needs a 49:1 (or 64:1) transformer at the feed end.",
                "A half wave on 40 m is also roughly a full wave on 20 m and 1½ waves on 15 m."
            ))
        }
    }

    val ANTENNA_PRESETS = listOf(
        "GMRS 462.6" to 462.6, "MURS 151.9" to 151.9, "2 m 146.52" to 146.52, "70 cm 446.0" to 446.0,
        "NOAA 162.475" to 162.475, "CB 27.185" to 27.185, "10 m 28.4" to 28.4, "20 m 14.2" to 14.2, "40 m 7.15" to 7.15
    )

    val ANTENNA_SAFETY = listOf(
        "Stay well clear of power lines: never put up an antenna where it could fall onto an overhead line.",
        "Transmitting needs the right license (ham bands, GMRS in the US); FRS radios may not use external antennas. Receive-only antennas need none.",
        "Disconnect and ground the coax during thunderstorms."
    )
}
