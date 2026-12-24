package com.kapamilya.serena.maps.core

import org.json.JSONObject
import java.util.Locale

/** A thing in the map data with its tags. [geometry] has one point for nodes. */
data class OsmElement(val id: String, val tags: Map<String, String>, val geometry: List<LatLng>, val center: LatLng)

/** Groups offered for "what is around me". */
enum class PlaceCategory {
    ALL, CONVENIENCE, STATION, BUS_STOP, RESTAURANT, CAFE, SUPERMARKET, PHARMACY, HOSPITAL, BANK, TOILETS, POST_OFFICE, CROSSING, SIGNALS
}

data class Place(
    val name: String,
    val position: LatLng,
    val address: String = "",
    /** key=value from the map, such as shop=convenience; used to say what kind of place it is. */
    val kind: String = "",
    val phone: String = "",
    val openingHours: String = ""
)

object Overpass {
    /** Longest walk or ride for which crosswalk and stairs data is asked for in one go. */
    const val MAX_HAZARD_ROUTE_M = 12_000.0
    private const val MAX_LINE_POINTS = 120

    fun hazardQuery(route: Route): String? {
        if (route.length > MAX_HAZARD_ROUTE_M || route.mode == TravelMode.CAR) return null
        var tolerance = 4.0
        var line = Geo.simplify(route.points, tolerance)
        while (line.size > MAX_LINE_POINTS && tolerance < 40) {
            tolerance *= 1.6
            line = Geo.simplify(route.points, tolerance)
        }
        if (line.size > MAX_LINE_POINTS) return null
        val path = line.joinToString(",") { "${f(it.lat)},${f(it.lon)}" }
        val around = "(around:${(15 + tolerance).toInt()},$path)"
        // Signals are often mapped in the middle of a wide street, further from the pavement than its crosswalks.
        val signals = "(around:${(HazardMatcher.SIGNALS_M + tolerance).toInt()},$path)"
        return "[out:json][timeout:20];(" +
            "node[\"highway\"=\"crossing\"]$around;" +
            "node[\"highway\"=\"traffic_signals\"]$signals;" +
            "node[\"railway\"~\"^(level_crossing|crossing)$\"]$around;" +
            "way[\"footway\"=\"crossing\"]$around;" +
            "way[\"highway\"=\"steps\"]$around;" +
            ");out tags geom 2000;"
    }

    fun placesQuery(at: LatLng, category: PlaceCategory, radius: Int): String {
        val a = "(around:$radius,${f(at.lat)},${f(at.lon)})"
        fun q(vararg filters: String) = filters.joinToString("") { "nwr$it$a;" }
        val body = when (category) {
            PlaceCategory.ALL -> q(
                "[\"name\"][\"shop\"]", "[\"name\"][\"amenity\"]", "[\"name\"][\"tourism\"]", "[\"name\"][\"office\"]",
                "[\"name\"][\"leisure\"]", "[\"name\"][\"railway\"=\"station\"]", "[\"name\"][\"highway\"=\"bus_stop\"]"
            )
            PlaceCategory.CONVENIENCE -> q("[\"shop\"=\"convenience\"]")
            PlaceCategory.STATION -> q("[\"railway\"~\"^(station|halt|tram_stop)$\"]")
            PlaceCategory.BUS_STOP -> q("[\"highway\"=\"bus_stop\"]")
            PlaceCategory.RESTAURANT -> q("[\"amenity\"~\"^(restaurant|fast_food|food_court)$\"]")
            PlaceCategory.CAFE -> q("[\"amenity\"=\"cafe\"]")
            PlaceCategory.SUPERMARKET -> q("[\"shop\"~\"^(supermarket|mall|department_store)$\"]")
            PlaceCategory.PHARMACY -> q("[\"amenity\"=\"pharmacy\"]", "[\"shop\"=\"chemist\"]")
            PlaceCategory.HOSPITAL -> q("[\"amenity\"~\"^(hospital|clinic|doctors|dentist)$\"]")
            PlaceCategory.BANK -> q("[\"amenity\"~\"^(bank|atm)$\"]")
            PlaceCategory.TOILETS -> q("[\"amenity\"=\"toilets\"]")
            PlaceCategory.POST_OFFICE -> q("[\"amenity\"=\"post_office\"]")
            PlaceCategory.CROSSING -> "node[\"highway\"=\"crossing\"]$a;node[\"railway\"~\"^(level_crossing|crossing)$\"]$a;"
            PlaceCategory.SIGNALS -> "node[\"highway\"=\"traffic_signals\"]$a;node[\"highway\"=\"crossing\"][\"crossing\"=\"traffic_signals\"]$a;" +
                "node[\"highway\"=\"crossing\"][\"crossing:signals\"~\"^(yes|separate|shared)$\"]$a;"
        }
        return "[out:json][timeout:15];($body);out tags center 80;"
    }

    fun parse(json: String): List<OsmElement> {
        val root = JSONObject(json)
        // A server that ran out of time answers 200 with a remark and only part of the data.
        val remark = root.optString("remark")
        if (remark.contains("error", ignoreCase = true) || remark.contains("timed out", ignoreCase = true)) {
            throw IllegalStateException("overpass: incomplete answer")
        }
        val arr = root.optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<OsmElement>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val tags = HashMap<String, String>()
            e.optJSONObject("tags")?.let { t -> for (k in t.keys()) tags[k] = t.optString(k) }
            val geometry = ArrayList<LatLng>()
            if (e.has("lat")) geometry.add(LatLng(e.getDouble("lat"), e.getDouble("lon")))
            e.optJSONArray("geometry")?.let { g ->
                for (n in 0 until g.length()) g.optJSONObject(n)?.let { geometry.add(LatLng(it.getDouble("lat"), it.getDouble("lon"))) }
            }
            val center = e.optJSONObject("center")?.let { LatLng(it.getDouble("lat"), it.getDouble("lon")) }
                ?: geometry.getOrNull(geometry.size / 2) ?: continue
            if (geometry.isEmpty()) geometry.add(center)
            out.add(OsmElement(e.optString("type") + "/" + e.optString("id"), tags, geometry, center))
        }
        return out.distinctBy { it.id }
    }

    /** [language] picks name:xx where the map has it. */
    fun places(elements: List<OsmElement>, from: LatLng, language: String): List<Place> =
        elements.map { e ->
            Place(
                name = nameOf(e.tags, language),
                position = e.center,
                address = "",
                kind = kindOf(e.tags),
                phone = e.tags["phone"] ?: e.tags["contact:phone"] ?: "",
                openingHours = e.tags["opening_hours"] ?: ""
            )
        }.sortedBy { Geo.distance(from, it.position) }
            // The same place is often mapped twice, as a point and as a building.
            .fold(ArrayList()) { acc, p ->
                if (acc.none { it.name == p.name && it.kind == p.kind && Geo.distance(it.position, p.position) < 40 }) acc.add(p)
                acc
            }

    fun nameOf(tags: Map<String, String>, language: String): String {
        val name = tags["name:$language"] ?: tags["name"] ?: tags["brand:$language"] ?: tags["brand"] ?: tags["operator"] ?: ""
        val branch = tags["branch:$language"] ?: tags["branch"] ?: ""
        return if (branch.isNotEmpty() && name.isNotEmpty() && !name.contains(branch)) "$name $branch" else name
    }

    fun kindOf(tags: Map<String, String>): String {
        if (tags["highway"] == "crossing" && HazardMatcher.signals(tags) == SignalInfo.SIGNALS) return "highway=crossing_signals"
        for (key in listOf("shop", "amenity", "railway", "highway", "tourism", "leisure", "office")) {
            tags[key]?.let { return "$key=$it" }
        }
        return ""
    }

    private fun f(v: Double): String = String.format(Locale.ROOT, "%.5f", v)
}

/** Puts crosswalks, stairs and level crossings from the map onto the route line. */
object HazardMatcher {
    /** Nodes and lines within this distance count as part of the route itself. */
    private const val ON_ROUTE_M = 4.0
    /** Crosswalks this close beside the route are worth hearing about; further ones belong to other streets. */
    private const val NEAR_M = 18.0
    private const val JOIN_M = 25.0
    /** Signals belong to the junction even when they are mapped in the middle of a wide street. */
    const val SIGNALS_M = 25.0

    fun match(route: Route, elements: List<OsmElement>): List<Hazard> {
        val near = ArrayList<Hazard>()
        val out = ArrayList<Hazard>()
        val junctions = ArrayList<Hazard>()
        for (e in elements) {
            val t = e.tags
            when {
                t["railway"] == "level_crossing" || t["railway"] == "crossing" -> {
                    val p = route.project(e.center) ?: continue
                    if (p.crossTrack <= ON_ROUTE_M) out.add(Hazard(HazardKind.LEVEL_CROSSING, p.along, name = t["name"] ?: ""))
                }
                t["highway"] == "steps" -> stepsOnRoute(route, e)?.let { out.add(it) }
                t["footway"] == "crossing" -> {
                    val span = spanOnRoute(route, e.geometry)
                    if (span != null) {
                        out.add(crossing(HazardKind.CROSSING_ON_ROUTE, minOf(span.first, span.second), t))
                    } else {
                        val p = route.project(e.center) ?: continue
                        if (p.crossTrack <= NEAR_M) near.add(crossing(HazardKind.CROSSING_NEAR, p.along, t))
                    }
                }
                t["highway"] == "crossing" -> {
                    val p = route.project(e.center) ?: continue
                    if (p.crossTrack <= NEAR_M && t["crossing"] != "no") near.add(crossing(HazardKind.CROSSING_NEAR, p.along, t))
                }
                // Signals of a junction. In Japan the junction's name is often written on them.
                t["highway"] == "traffic_signals" -> {
                    val p = route.project(e.center) ?: continue
                    if (p.crossTrack <= SIGNALS_M) {
                        junctions.add(Hazard(HazardKind.JUNCTION, p.along, SignalInfo.SIGNALS, name = t["name"] ?: ""))
                        if (t["crossing"] == "traffic_signals") near.add(crossing(HazardKind.CROSSING_NEAR, p.along, t))
                    }
                }
            }
        }
        // A crosswalk drawn as a line usually has a point in its middle too; one announcement is enough.
        val on = out.filter { it.kind == HazardKind.CROSSING_ON_ROUTE }
        val rest = near.filter { n -> on.none { kotlin.math.abs(it.along - n.along) < JOIN_M } }
        val onJoined = out.map { h ->
            if (h.kind != HazardKind.CROSSING_ON_ROUTE || h.signals != SignalInfo.UNKNOWN) h
            else near.filter { kotlin.math.abs(it.along - h.along) < 12 }.fold(h) { a, b -> fill(a, b) }
        }
        val crossings = (onJoined + joinCrossings(rest)).map { h ->
            if (h.kind != HazardKind.CROSSING_NEAR && h.kind != HazardKind.CROSSING_ON_ROUTE) return@map h
            val at = junctions.filter { kotlin.math.abs(it.along - h.along) < JOIN_M }
            if (at.isEmpty()) h else h.copy(junctionSignals = true, name = at.firstOrNull { it.name.isNotEmpty() }?.name ?: "")
        }
        // Both sides of one named junction: one call before it, not two.
        val joined = ArrayList<Hazard>()
        for (h in crossings.sortedBy { it.along }) {
            val i = joined.indexOfLast { it.kind == HazardKind.CROSSING_NEAR }
            val last = joined.getOrNull(i)
            if (h.kind == HazardKind.CROSSING_NEAR && last != null && h.name.isNotEmpty() && h.name == last.name && h.along - last.along < 45) {
                joined[i] = last.copy(
                    count = last.count + h.count, signals = joinSignals(last.signals, h.signals),
                    signalSound = if (last.signalSound == true || h.signalSound == true) true else null,
                    tactilePaving = if (last.tactilePaving == true || h.tactilePaving == true) true else null
                )
            } else joined.add(h)
        }
        val alone = ArrayList<Hazard>()
        for (j in junctions.sortedBy { it.along }) {
            if (crossings.any { it.junctionSignals && kotlin.math.abs(it.along - j.along) < JOIN_M }) continue
            val last = alone.lastOrNull()
            if (last != null && j.along - last.along < JOIN_M) {
                if (last.name.isEmpty()) alone[alone.size - 1] = last.copy(name = j.name)
            } else alone.add(j)
        }
        return (joined + alone).sortedBy { it.along }
    }

    /** Several crosswalks at one junction become one hazard with a count. */
    private fun joinCrossings(list: List<Hazard>): List<Hazard> {
        val out = ArrayList<Hazard>()
        for (h in list.sortedBy { it.along }) {
            val last = out.lastOrNull()
            if (last != null && h.along - last.along < JOIN_M) {
                out[out.size - 1] = last.copy(
                    count = last.count + 1,
                    signals = joinSignals(last.signals, h.signals),
                    signalSound = if (last.signalSound == true || h.signalSound == true) true else null,
                    tactilePaving = if (last.tactilePaving == true || h.tactilePaving == true) true else null
                )
            } else {
                out.add(h)
            }
        }
        return out
    }

    /** "No signals" is only said when every crosswalk there is mapped that way. */
    private fun joinSignals(a: SignalInfo, b: SignalInfo): SignalInfo = when {
        a == SignalInfo.SIGNALS || b == SignalInfo.SIGNALS -> SignalInfo.SIGNALS
        a == SignalInfo.UNKNOWN || b == SignalInfo.UNKNOWN -> SignalInfo.UNKNOWN
        else -> SignalInfo.NO_SIGNALS
    }

    private fun fill(a: Hazard, b: Hazard) = a.copy(
        signals = if (a.signals == SignalInfo.UNKNOWN) b.signals else a.signals,
        signalSound = a.signalSound ?: b.signalSound,
        tactilePaving = a.tactilePaving ?: b.tactilePaving
    )

    fun crossing(kind: HazardKind, along: Double, t: Map<String, String>): Hazard = Hazard(
        kind, along,
        signals = signals(t),
        signalSound = yesNo(t["traffic_signals:sound"]),
        tactilePaving = yesNo(t["tactile_paving"])
    )

    fun signals(t: Map<String, String>): SignalInfo = when {
        t["crossing:signals"] in setOf("yes", "separate", "shared") -> SignalInfo.SIGNALS
        t["crossing"] == "traffic_signals" -> SignalInfo.SIGNALS
        t["crossing:signals"] == "no" -> SignalInfo.NO_SIGNALS
        t["crossing"] in setOf("uncontrolled", "unmarked") -> SignalInfo.NO_SIGNALS
        else -> SignalInfo.UNKNOWN
    }

    private fun yesNo(v: String?): Boolean? = when (v) {
        null, "", "unknown" -> null
        "no" -> false
        else -> true
    }

    private fun stepsOnRoute(route: Route, e: OsmElement): Hazard? {
        val span = spanOnRoute(route, e.geometry) ?: return null
        // incline=up means up in the direction the line is drawn.
        val drawnAlongRoute = span.second >= span.first
        val up = when (e.tags["incline"]) {
            "up" -> drawnAlongRoute
            "down" -> !drawnAlongRoute
            else -> null
        }
        return Hazard(
            HazardKind.STEPS, minOf(span.first, span.second),
            tactilePaving = yesNo(e.tags["tactile_paving"]),
            stepCount = e.tags["step_count"]?.trim()?.toIntOrNull(),
            handrail = yesNo(e.tags["handrail"]),
            goingUp = up
        )
    }

    /** Start and end of a mapped line on the route, or null when the route does not go over it. */
    private fun spanOnRoute(route: Route, line: List<LatLng>): Pair<Double, Double>? {
        if (line.size < 2) return null
        val hits = line.map { route.project(it) ?: return null }
        if (hits.any { it.crossTrack > ON_ROUTE_M }) return null
        val first = hits.first().along
        val last = hits.last().along
        val lineLength = line.zipWithNext { a, b -> Geo.distance(a, b) }.sum()
        // A line that only touches the route at one point is not walked over.
        return if (kotlin.math.abs(last - first) >= lineLength * 0.6) first to last else null
    }

    /** Joins what the router said and what the map data says, so nothing is announced twice. */
    fun merge(a: List<Hazard>, b: List<Hazard>): List<Hazard> {
        val extra = b.toMutableList()
        val out = ArrayList<Hazard>()
        for (h in a) {
            // The router's "junction with signals" is the same junction the map data describes in detail.
            if (h.kind == HazardKind.JUNCTION && extra.any { (it.junctionSignals || it.kind == HazardKind.JUNCTION) && kotlin.math.abs(it.along - h.along) < JOIN_M }) continue
            // A wide street has two lanes and so two junctions; one call is enough.
            if (h.kind == HazardKind.JUNCTION && h.name.isNotEmpty() && out.any { it.kind == h.kind && it.name == h.name && h.along - it.along < 40 }) continue
            val same = extra.firstOrNull { it.kind == h.kind && kotlin.math.abs(it.along - h.along) < 20 }
            if (same != null) {
                extra.remove(same)
                out.add(same)
            } else {
                out.add(h)
            }
        }
        return (out + extra).sortedBy { it.along }
    }
}
