package com.kapamilya.serena.maps

import android.content.Context
import com.kapamilya.serena.maps.core.Cardinal
import com.kapamilya.serena.maps.core.EyeSighting
import com.kapamilya.serena.maps.core.Hazard
import com.kapamilya.serena.maps.core.HazardKind
import com.kapamilya.serena.maps.core.Maneuver
import com.kapamilya.serena.maps.core.ManeuverKind
import com.kapamilya.serena.maps.core.MappedLight
import com.kapamilya.serena.maps.core.NavEvent
import com.kapamilya.serena.maps.core.Place
import com.kapamilya.serena.maps.core.RelativeDirection
import com.kapamilya.serena.maps.core.Route
import com.kapamilya.serena.maps.core.SignalInfo
import com.kapamilya.serena.maps.core.TravelMode
import java.util.Locale
import kotlin.math.roundToInt

/** Turns what the engine found into sentences. [context] must already be in the chosen language (see [Lang.wrap]). */
class Phrases(private val context: Context) {
    private fun s(id: Int, vararg a: Any): String = if (a.isEmpty()) context.getString(id) else context.getString(id, *a)

    // ------------------------------------------------------------ distances and time

    /** Rounded the way people say it; GPS is not exact to the metre anyway. */
    fun distance(meters: Double): String {
        if (Prefs.feet(context)) {
            val feet = meters * 3.28084
            return if (feet < 1000) s(R.string.unit_feet, round(feet, if (feet < 100) 10 else 50).coerceAtLeast(10))
            else s(R.string.unit_miles, oneDecimal(meters / 1609.344))
        }
        return when {
            meters < 995 -> s(R.string.unit_meters, round(meters, if (meters < 100) 5 else 10).coerceAtLeast(5))
            meters < 20_000 -> s(R.string.unit_km, oneDecimal(meters / 1000))
            else -> s(R.string.unit_km, (meters / 1000).roundToInt().toString())
        }
    }

    private fun round(v: Double, step: Int) = (v / step).roundToInt() * step
    private fun oneDecimal(v: Double) = String.format(Lang.locale(context), "%.1f", v).let {
        if (it.endsWith(".0") || it.endsWith(",0")) it.dropLast(2) else it
    }

    fun duration(seconds: Double): String {
        val minutes = (seconds / 60).roundToInt().coerceAtLeast(1)
        return if (minutes < 60) s(R.string.time_minutes, minutes)
        else if (minutes % 60 == 0) s(R.string.time_hours, minutes / 60)
        else s(R.string.time_hours_minutes, minutes / 60, minutes % 60)
    }

    // ------------------------------------------------------------ directions

    fun direction(d: RelativeDirection): String = s(
        when (d) {
            RelativeDirection.FRONT -> R.string.dir_front
            RelativeDirection.FRONT_RIGHT -> R.string.dir_front_right
            RelativeDirection.RIGHT -> R.string.dir_right
            RelativeDirection.BACK_RIGHT -> R.string.dir_back_right
            RelativeDirection.BEHIND -> R.string.dir_behind
            RelativeDirection.BACK_LEFT -> R.string.dir_back_left
            RelativeDirection.LEFT -> R.string.dir_left
            RelativeDirection.FRONT_LEFT -> R.string.dir_front_left
        }
    )

    fun cardinal(bearing: Double): String = s(
        when (Cardinal.of(bearing)) {
            Cardinal.N -> R.string.card_n
            Cardinal.NE -> R.string.card_ne
            Cardinal.E -> R.string.card_e
            Cardinal.SE -> R.string.card_se
            Cardinal.S -> R.string.card_s
            Cardinal.SW -> R.string.card_sw
            Cardinal.W -> R.string.card_w
            Cardinal.NW -> R.string.card_nw
        }
    )

    /** "to your right" when the phone knows where it points, otherwise only the compass direction. */
    fun whereTo(bearing: Double, heading: Double?): String =
        if (heading == null) s(R.string.toward_cardinal, cardinal(bearing))
        else s(R.string.toward_relative, direction(RelativeDirection.of(bearing - heading)), cardinal(bearing))

    // ------------------------------------------------------------ turns

    fun mode(m: TravelMode): String = s(
        when (m) {
            TravelMode.WALK -> R.string.mode_walk
            TravelMode.BICYCLE -> R.string.mode_bicycle
            TravelMode.CAR -> R.string.mode_car
        }
    )

    private fun bare(m: Maneuver): String = when (m.kind) {
        ManeuverKind.ROUNDABOUT_ENTER ->
            if (m.roundaboutExit > 0) s(R.string.man_roundabout_exit_no, m.roundaboutExit) else s(R.string.man_roundabout)
        else -> s(
            when (m.kind) {
                ManeuverKind.START, ManeuverKind.STRAIGHT -> R.string.man_straight
                ManeuverKind.SLIGHT_RIGHT -> R.string.man_slight_right
                ManeuverKind.RIGHT -> R.string.man_right
                ManeuverKind.SHARP_RIGHT -> R.string.man_sharp_right
                ManeuverKind.SLIGHT_LEFT -> R.string.man_slight_left
                ManeuverKind.LEFT -> R.string.man_left
                ManeuverKind.SHARP_LEFT -> R.string.man_sharp_left
                ManeuverKind.U_TURN -> R.string.man_u_turn
                ManeuverKind.KEEP_RIGHT -> R.string.man_keep_right
                ManeuverKind.KEEP_LEFT -> R.string.man_keep_left
                ManeuverKind.KEEP_STRAIGHT -> R.string.man_keep_straight
                ManeuverKind.RAMP_RIGHT -> R.string.man_ramp_right
                ManeuverKind.RAMP_LEFT -> R.string.man_ramp_left
                ManeuverKind.RAMP_STRAIGHT -> R.string.man_ramp_straight
                ManeuverKind.EXIT_RIGHT -> R.string.man_exit_right
                ManeuverKind.EXIT_LEFT -> R.string.man_exit_left
                ManeuverKind.MERGE -> R.string.man_merge
                ManeuverKind.ROUNDABOUT_EXIT -> R.string.man_roundabout_leave
                ManeuverKind.FERRY_ENTER -> R.string.man_ferry_enter
                ManeuverKind.FERRY_EXIT -> R.string.man_ferry_exit
                ManeuverKind.ELEVATOR -> R.string.man_elevator
                ManeuverKind.STEPS -> R.string.man_steps
                ManeuverKind.ESCALATOR -> R.string.man_escalator
                ManeuverKind.BUILDING_ENTER -> R.string.man_building_enter
                ManeuverKind.BUILDING_EXIT -> R.string.man_building_exit
                ManeuverKind.ROUNDABOUT_ENTER -> R.string.man_roundabout
                ManeuverKind.SHIFT_RIGHT -> R.string.man_shift_right
                ManeuverKind.SHIFT_LEFT -> R.string.man_shift_left
                ManeuverKind.ARRIVE -> R.string.man_arrive
            }
        )
    }

    /**
     * The map sometimes holds a street's name in two languages, together or one after the other.
     * Takes the one that fits the language spoken; a bare number is a road number.
     */
    fun street(names: List<String>): String? {
        val all = names.flatMap { it.split("/", ";") }.map { it.trim() }.filter { it.isNotEmpty() }
        val name = all.firstOrNull { n -> n.any { it.isLetter() } && n.any { it.code > 0x2E80 } == (Lang.code(context) == "ja") }
            ?: all.firstOrNull { n -> n.any { it.isLetter() } } ?: all.firstOrNull() ?: return null
        return if (name.all { it.isDigit() }) s(R.string.road_number, name) else name
    }

    /** "turn right onto Sakura-dori", as part of a sentence. */
    fun action(m: Maneuver): String {
        var text = bare(m)
        if (m.kind == ManeuverKind.ARRIVE) return text
        if (m.kind == ManeuverKind.SHIFT_RIGHT || m.kind == ManeuverKind.SHIFT_LEFT) return text
        val street = street(m.streetNames)
        val toward = m.toward.take(2).joinToString(s(R.string.list_and))
        text = when {
            toward.isNotEmpty() -> s(R.string.act_toward, text, toward)
            street != null -> s(R.string.act_street, text, street)
            else -> text
        }
        if (m.exitNumber.isNotEmpty()) text = s(R.string.act_exit_number, text, m.exitNumber)
        return text
    }

    fun event(e: NavEvent, mode: TravelMode, heading: Double? = null): String = sentence(
        when (e) {
            NavEvent.Started -> ""
            is NavEvent.ToRoute -> s(R.string.say_to_route, distance(e.distance), whereTo(e.bearing, heading))
            is NavEvent.Approach -> withThen(s(R.string.say_approach, distance(e.distance), action(e.maneuver)), e.then, e.thenIn)
            is NavEvent.Now -> withThen(
                // GPS is a few metres off, which matters on foot. "About here" is the honest wording.
                s(if (mode == TravelMode.WALK) R.string.say_now_walk else R.string.say_now, action(e.maneuver)), e.then, e.thenIn
            )
            is NavEvent.GoOn -> s(R.string.say_go_on, distance(e.distance), action(e.next))
            is NavEvent.HazardAhead ->
                if (e.imminent) s(R.string.say_hazard_now, hazard(e.hazard)) else s(R.string.say_hazard, distance(e.distance), hazard(e.hazard))
            is NavEvent.OffRoute -> s(R.string.say_off_route)
            NavEvent.WrongWay -> s(R.string.say_wrong_way)
            is NavEvent.WeakGps -> s(R.string.say_weak_gps, distance(e.accuracy))
            NavEvent.GpsGood -> s(R.string.say_gps_good)
            is NavEvent.Arrived ->
                if (e.direction == null) s(R.string.say_arrived)
                else s(R.string.say_arrived_direction, direction(e.direction), distance(e.distance))
        }
    )

    /**
     * "In about 40 metres there are traffic lights. Please be careful." Only that they are there: the map
     * knows no colour, and nothing here may sound as if it were time to cross.
     */
    fun signals(e: NavEvent.HazardAhead, details: Boolean): String {
        val h = e.hazard
        val lead = sentence(if (e.imminent) s(R.string.say_signals_now) else s(R.string.say_signals, distance(e.distance)))
        val p = ArrayList<String>()
        if (e.imminent) {
            if (h.kind == HazardKind.CROSSING_ON_ROUTE) p.add(s(R.string.hz_crossing_on))
        } else if (details || h.kind == HazardKind.CROSSING_ON_ROUTE) {
            street(listOf(h.name))?.let { p.add(it) }
            if (h.kind != HazardKind.JUNCTION) {
                p.add(
                    when {
                        h.kind == HazardKind.CROSSING_ON_ROUTE -> s(R.string.hz_crossing_on)
                        h.count > 1 -> s(R.string.hz_crossings_near, h.count)
                        else -> s(R.string.hz_crossing_near)
                    }
                )
                if (h.signals == SignalInfo.UNKNOWN) p.add(s(R.string.hz_signals_unknown_here))
                if (h.signals == SignalInfo.NO_SIGNALS) p.add(s(R.string.hz_signals_no_here))
                if (h.signalSound == true) p.add(s(R.string.hz_signal_sound))
                if (h.tactilePaving == true) p.add(s(R.string.hz_tactile))
            }
        }
        return if (p.isEmpty()) lead else lead + s(R.string.sentence_gap) + sentence(p.joinToString(s(R.string.list_comma)))
    }

    /** What the camera found. "Maybe" stays in unless the map has traffic lights there too. [careful] when it was not asked for. */
    fun eye(e: EyeSighting, careful: Boolean = false): String {
        val where = e.directions.joinToString(s(R.string.list_and)) { direction(it) }
        val p = arrayListOf(s(if (e.sure) R.string.eye_sure else R.string.eye_maybe, where))
        e.mapDistance?.let { p.add(s(R.string.eye_map_distance, distance(it))) }
        if (careful) p.add(s(R.string.eye_careful))
        return p.joinToString(s(R.string.sentence_gap)) { sentence(it) }
    }

    /** [near] are the closest traffic lights on the map, if any. */
    fun eyeNothing(near: MappedLight?): String {
        val none = s(R.string.eye_nothing)
        if (near == null) return none
        val where = near.relativeDeg?.let { s(R.string.list_comma) + direction(RelativeDirection.of(it)) } ?: ""
        return none + s(R.string.sentence_gap) + sentence(s(R.string.eye_nothing_map, distance(near.distance)) + where)
    }

    private fun withThen(text: String, then: Maneuver?, thenIn: Double): String =
        if (then == null) text else s(R.string.say_then, text, distance(thenIn), bare(then))

    /** First announcement: which way to set off. */
    fun start(route: Route, heading: Double?, firstTurn: Maneuver, distanceToTurn: Double, along: Double = 0.0): String {
        val out = StringBuilder(s(R.string.say_start, whereTo(route.bearingAt(along, 15.0), heading)))
        out.append(s(R.string.sentence_gap)).append(sentence(s(R.string.say_go_on, distance(distanceToTurn), action(firstTurn))))
        return sentence(out.toString())
    }

    fun summary(route: Route): String {
        val parts = arrayListOf(s(R.string.sum_distance_time, mode(route.mode), distance(route.length), duration(route.durationSeconds)))
        val h = route.hazards
        val stairs = h.count { it.kind == HazardKind.STEPS }
        val rail = h.count { it.kind == HazardKind.LEVEL_CROSSING }
        val cross = h.filter { it.kind == HazardKind.CROSSING_NEAR || it.kind == HazardKind.CROSSING_ON_ROUTE }.sumOf { it.count }
        if (stairs > 0) parts.add(s(R.string.sum_stairs, stairs))
        if (rail > 0) parts.add(s(R.string.sum_rail, rail))
        val lights = h.count { it.hasSignals }
        if (lights > 0) parts.add(s(R.string.sum_signals, lights))
        if (cross > 0) parts.add(s(R.string.sum_crossings, cross))
        if (route.mode != TravelMode.CAR) {
            parts.add(s(if (route.hazardDataComplete) R.string.sum_map_gaps else R.string.sum_no_hazard_data))
        }
        return parts.joinToString(s(R.string.sentence_gap))
    }

    /** One line for the list of steps. */
    fun step(m: Maneuver): String = when {
        m.kind == ManeuverKind.ARRIVE -> sentence(bare(m))
        m.length > 0 -> sentence(s(R.string.step_line, action(m), distance(m.length)))
        else -> sentence(action(m))
    }

    // ------------------------------------------------------------ things on the way

    fun hazard(h: Hazard): String {
        val p = ArrayList<String>()
        when (h.kind) {
            HazardKind.CROSSING_NEAR, HazardKind.CROSSING_ON_ROUTE -> {
                // The signals are said once: with the crosswalk when it has its own, otherwise with the junction.
                if (h.junctionSignals) p.add(s(if (h.signals == SignalInfo.SIGNALS) R.string.hz_junction else R.string.hz_junction_signals))
                street(listOf(h.name))?.let { p.add(it) }
                p.add(
                    when {
                        h.kind == HazardKind.CROSSING_ON_ROUTE -> s(R.string.hz_crossing_on)
                        h.count > 1 -> s(R.string.hz_crossings_near, h.count)
                        else -> s(R.string.hz_crossing_near)
                    }
                )
                p.add(
                    s(
                        when (h.signals) {
                            SignalInfo.SIGNALS -> R.string.hz_signals_yes
                            SignalInfo.NO_SIGNALS -> if (h.junctionSignals) R.string.hz_signals_no_here else R.string.hz_signals_no
                            SignalInfo.UNKNOWN -> if (h.junctionSignals) R.string.hz_signals_unknown_here else R.string.hz_signals_unknown
                        }
                    )
                )
                if (h.signalSound == true) p.add(s(R.string.hz_signal_sound))
                if (h.tactilePaving == true) p.add(s(R.string.hz_tactile))
            }
            HazardKind.STEPS -> {
                p.add(
                    s(
                        when (h.goingUp) {
                            true -> R.string.hz_steps_up
                            false -> R.string.hz_steps_down
                            null -> R.string.hz_steps
                        }
                    )
                )
                h.stepCount?.let { p.add(s(R.string.hz_step_count, it)) }
                if (h.handrail == true) p.add(s(R.string.hz_handrail))
                if (h.tactilePaving == true) p.add(s(R.string.hz_tactile))
            }
            HazardKind.JUNCTION -> {
                p.add(s(if (h.signals == SignalInfo.SIGNALS) R.string.hz_junction_signals else R.string.hz_junction))
                street(listOf(h.name))?.let { p.add(it) }
            }
            HazardKind.LEVEL_CROSSING -> p.add(s(R.string.hz_level_crossing))
            HazardKind.ELEVATOR -> p.add(s(R.string.hz_elevator))
            HazardKind.GATE -> p.add(s(R.string.hz_gate))
            HazardKind.BOLLARD -> p.add(s(R.string.hz_bollard))
            HazardKind.BRIDGE -> p.add(s(R.string.hz_bridge))
            HazardKind.TUNNEL -> p.add(s(R.string.hz_tunnel))
        }
        return p.joinToString(s(R.string.list_comma))
    }

    // ------------------------------------------------------------ places

    fun placeName(p: Place): String = p.name.ifBlank { kind(p.kind).ifBlank { s(R.string.place_unnamed) } }

    /** "Lawson, convenience store, 120 metres, front right" */
    fun placeLine(p: Place, meters: Double?, bearing: Double?, heading: Double?): String {
        val parts = arrayListOf(placeName(p))
        val k = kind(p.kind)
        if (k.isNotEmpty() && k != parts[0]) parts.add(k)
        if (meters != null) parts.add(distance(meters))
        if (bearing != null) parts.add(if (heading == null) cardinal(bearing) else direction(RelativeDirection.of(bearing - heading)))
        if (p.address.isNotEmpty()) parts.add(p.address)
        return parts.joinToString(s(R.string.list_comma))
    }

    fun kind(tag: String): String {
        val id = KINDS[tag] ?: when {
            tag.startsWith("shop=") -> R.string.kind_shop
            tag.startsWith("office=") -> R.string.kind_office
            else -> return ""
        }
        return s(id)
    }

    /** Capital letter at the start and a full stop at the end, where the language uses them. */
    private fun sentence(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return t
        val first = t.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        return if (first.last() in ".。!?！？") first else first + s(R.string.full_stop)
    }

    private companion object {
        val KINDS = mapOf(
            "shop=convenience" to R.string.kind_convenience, "shop=supermarket" to R.string.kind_supermarket,
            "shop=mall" to R.string.kind_mall, "shop=department_store" to R.string.kind_mall,
            "shop=bakery" to R.string.kind_bakery, "shop=chemist" to R.string.kind_drugstore,
            "shop=clothes" to R.string.kind_clothes, "shop=hairdresser" to R.string.kind_hairdresser,
            "amenity=restaurant" to R.string.kind_restaurant, "amenity=fast_food" to R.string.kind_fast_food,
            "amenity=cafe" to R.string.kind_cafe, "amenity=pharmacy" to R.string.kind_pharmacy,
            "amenity=hospital" to R.string.kind_hospital, "amenity=clinic" to R.string.kind_clinic,
            "amenity=doctors" to R.string.kind_clinic, "amenity=dentist" to R.string.kind_dentist,
            "amenity=bank" to R.string.kind_bank, "amenity=atm" to R.string.kind_atm,
            "amenity=post_office" to R.string.kind_post, "amenity=toilets" to R.string.kind_toilets,
            "amenity=police" to R.string.kind_police, "amenity=school" to R.string.kind_school,
            "amenity=kindergarten" to R.string.kind_school, "amenity=library" to R.string.kind_library,
            "amenity=parking" to R.string.kind_parking, "amenity=fuel" to R.string.kind_fuel,
            "amenity=place_of_worship" to R.string.kind_worship, "amenity=townhall" to R.string.kind_townhall,
            "railway=station" to R.string.kind_station, "railway=halt" to R.string.kind_station,
            "railway=stop" to R.string.kind_station, "railway=tram_stop" to R.string.kind_tram, "highway=bus_stop" to R.string.kind_bus_stop,
            "highway=crossing" to R.string.kind_crossing, "highway=traffic_signals" to R.string.kind_signals,
            "highway=crossing_signals" to R.string.kind_crossing_signals,
            "railway=level_crossing" to R.string.kind_level_crossing, "railway=crossing" to R.string.kind_level_crossing,
            "leisure=park" to R.string.kind_park, "tourism=hotel" to R.string.kind_hotel, "tourism=museum" to R.string.kind_museum
        )
    }
}
