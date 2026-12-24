package com.kapamilya.serena.guide.device

import android.content.Context
import com.kapamilya.serena.guide.core.R
import com.kapamilya.serena.guide.core.*
import java.util.Locale

/**
 * Puts what was seen into words, in the five languages. It never says that a way is free or safe, in any language:
 * the strings have no such sentence (GuidePhrasesTest checks the files).
 *
 * A host app may use its own words instead; everything it needs is in [Sighting].
 */
class GuidePhrases(private val c: Context, private val feet: () -> Boolean) {
    private val r get() = c.resources

    fun get(id: Int, vararg args: Any): String = if (args.isEmpty()) r.getString(id) else r.getString(id, *args)
    fun framing(f: Framing): String = r.getStringArray(R.array.guide_framing)[f.ordinal]

    fun name(t: Thing): String = r.getString(NAMES.getValue(t))
    fun direction(d: Direction): String = r.getStringArray(R.array.guide_directions)[d.ordinal]
    fun nearness(n: Nearness): String = r.getStringArray(R.array.guide_nearness)[n.ordinal]
    fun side(s: Side): String = r.getStringArray(R.array.guide_sides)[s.ordinal]
    fun notice(n: GuideNotice): String = r.getStringArray(R.array.guide_notices)[n.ordinal]
    fun level(l: ReadingLevel): String = r.getStringArray(R.array.guide_levels)[l.ordinal]

    fun metres(m: Float): String {
        val v = if (feet()) m * 3.28084f else m
        // Finer than half a unit would pretend to be more exact than it is.
        val n = if (v < 10f) Math.round(v * 2) / 2f else Math.round(v).toFloat()
        val s = if (n % 1f == 0f) n.toInt().toString() else String.format(locale(), "%.1f", n)
        return r.getString(if (feet()) R.string.guide_feet else R.string.guide_metres, s)
    }

    private fun locale(): Locale = r.configuration.locales[0]

    fun what(g: Group): String {
        val s = g.first
        if (s.thing == Thing.TEXT) return r.getString(R.string.guide_writing, s.text.orEmpty())
        val n = name(s.thing)
        val named = when {
            g.count == 1 -> n
            s.thing == Thing.PERSON -> r.getString(R.string.guide_people, g.count)
            g.count <= 9 -> r.getString(R.string.guide_several, n, g.count)
            else -> r.getString(R.string.guide_lots, n)
        }
        return if (s.thing.unsure || s.confidence < 0.55f) r.getString(R.string.guide_looks_like, named) else named
    }

    fun group(g: Group, withDirection: Boolean = true): String {
        val s = g.first
        val near = s.measuredMeters?.let { metres(it) } ?: s.nearness?.let { nearness(it) }
        val base = when {
            withDirection && near != null -> r.getString(R.string.guide_item, direction(s.direction), near, what(g))
            withDirection -> r.getString(R.string.guide_item_no_distance, direction(s.direction), what(g))
            near != null -> r.getString(R.string.guide_item_no_direction, near, what(g))
            else -> what(g)
        }
        return when (s.collision) {
            Collision.COMING_CLOSER -> r.getString(R.string.guide_coming, base)
            Collision.IN_THE_WAY -> r.getString(R.string.guide_watch_out, base)
            Collision.NONE -> base
        }
    }

    fun text(a: Announcement): String = when (a) {
        is Announcement.Things -> a.groups.joinToString(r.getString(R.string.guide_between)) { group(it) }
        is Announcement.Background -> r.getString(R.string.guide_background, a.things.joinToString(r.getString(R.string.guide_and)) { name(it) })
    }

    /** The full answer for one side, with how old it is, or that it is not known. */
    fun side(s: Side, view: SideView, all: List<Sighting>, max: Int = 8): String {
        val here = all.filter { s.contains(it.relativeDeg) }
        if (view == SideView.NOT_SEEN && here.isEmpty()) return r.getString(R.string.guide_side_unseen, side(s))
        if (here.isEmpty()) return r.getString(if (view == SideView.SEEN_NOW) R.string.guide_side_nothing_found else R.string.guide_side_nothing_found_before, side(s))
        val groups = here.groupBy { listOf(it.thing, it.nearness, it.direction, if (it.thing == Thing.TEXT) it.id else 0L) }.values.map { Group(it) }
        val said = groups.take(max).joinToString(r.getString(R.string.guide_between)) { group(it.copy(sightings = it.sightings.map { x -> x.copy(collision = Collision.NONE) }), withDirection = false) }
        val more = groups.size - max
        val b = StringBuilder(r.getString(R.string.guide_side_list, side(s), said))
        if (more > 0) b.append(' ').append(r.getString(R.string.guide_more, more))
        val oldest = here.filter { !it.inView }.maxOfOrNull { it.ageMs }
        if (oldest != null && oldest >= 2_000) b.append(' ').append(r.getString(R.string.guide_seen_ago, (oldest / 1000).toInt()))
        if (view == SideView.NOT_SEEN) b.append(' ').append(r.getString(R.string.guide_side_partly))
        return b.toString()
    }

    fun health(h: GuideHealth): String {
        val t = h.batteryCelsius?.let { String.format(locale(), "%.0f", it) } ?: "?"
        return r.getString(R.string.guide_health, String.format(locale(), "%.1f", h.looksPerSecond), h.detectorMs, h.sceneMs, h.readerMs, t) + " " +
            r.getString(if (h.seesBehind) R.string.guide_health_rear_camera else if (h.remembersTurning) R.string.guide_health_rear_memory else R.string.guide_health_no_rear)
    }

    companion object {
        /** Every [Thing] has a string called guide_thing_<name>. */
        val NAMES: Map<Thing, Int> = mapOf(
            Thing.PERSON to R.string.guide_thing_person,
            Thing.BICYCLE to R.string.guide_thing_bicycle,
            Thing.MOTORCYCLE to R.string.guide_thing_motorcycle,
            Thing.CAR to R.string.guide_thing_car,
            Thing.BUS to R.string.guide_thing_bus,
            Thing.TRUCK to R.string.guide_thing_truck,
            Thing.TRAIN to R.string.guide_thing_train,
            Thing.WHEELCHAIR to R.string.guide_thing_wheelchair,
            Thing.DOG to R.string.guide_thing_dog,
            Thing.CAT to R.string.guide_thing_cat,
            Thing.BIRD to R.string.guide_thing_bird,
            Thing.ANIMAL to R.string.guide_thing_animal,
            Thing.STAIRS to R.string.guide_thing_stairs,
            Thing.PLATFORM to R.string.guide_thing_platform,
            Thing.RAILWAY to R.string.guide_thing_railway,
            Thing.WATER to R.string.guide_thing_water,
            Thing.ROAD to R.string.guide_thing_road,
            Thing.DOOR to R.string.guide_thing_door,
            Thing.POLE to R.string.guide_thing_pole,
            Thing.BIN to R.string.guide_thing_bin,
            Thing.LADDER to R.string.guide_thing_ladder,
            Thing.FIRE_HYDRANT to R.string.guide_thing_fire_hydrant,
            Thing.PARKING_METER to R.string.guide_thing_parking_meter,
            Thing.BENCH to R.string.guide_thing_bench,
            Thing.CHAIR to R.string.guide_thing_chair,
            Thing.SOFA to R.string.guide_thing_sofa,
            Thing.BED to R.string.guide_thing_bed,
            Thing.TABLE to R.string.guide_thing_table,
            Thing.PLANT to R.string.guide_thing_plant,
            Thing.REFRIGERATOR to R.string.guide_thing_refrigerator,
            Thing.TOILET to R.string.guide_thing_toilet,
            Thing.SUITCASE to R.string.guide_thing_suitcase,
            Thing.FENCE to R.string.guide_thing_fence,
            Thing.WALL to R.string.guide_thing_wall,
            Thing.TREE to R.string.guide_thing_tree,
            Thing.PAVEMENT to R.string.guide_thing_pavement,
            Thing.WINDOW to R.string.guide_thing_window,
            Thing.SHELF to R.string.guide_thing_shelf,
            Thing.COUNTER to R.string.guide_thing_counter,
            Thing.CABINET to R.string.guide_thing_cabinet,
            Thing.CURTAIN to R.string.guide_thing_curtain,
            Thing.MIRROR to R.string.guide_thing_mirror,
            Thing.LIGHT to R.string.guide_thing_light,
            Thing.BUILDING to R.string.guide_thing_building,
            Thing.BRIDGE to R.string.guide_thing_bridge,
            Thing.TENT to R.string.guide_thing_tent,
            Thing.GRASS to R.string.guide_thing_grass,
            Thing.SAND to R.string.guide_thing_sand,
            Thing.SNOW to R.string.guide_thing_snow,
            Thing.GRAVEL to R.string.guide_thing_gravel,
            Thing.TRAFFIC_LIGHT to R.string.guide_thing_traffic_light,
            Thing.STOP_SIGN to R.string.guide_thing_stop_sign,
            Thing.BOAT to R.string.guide_thing_boat,
            Thing.AIRPLANE to R.string.guide_thing_airplane,
            Thing.BACKPACK to R.string.guide_thing_backpack,
            Thing.BAG to R.string.guide_thing_bag,
            Thing.UMBRELLA to R.string.guide_thing_umbrella,
            Thing.BALL to R.string.guide_thing_ball,
            Thing.SPORTS_GOODS to R.string.guide_thing_sports_goods,
            Thing.BOTTLE to R.string.guide_thing_bottle,
            Thing.CUP to R.string.guide_thing_cup,
            Thing.CUTLERY to R.string.guide_thing_cutlery,
            Thing.BOWL to R.string.guide_thing_bowl,
            Thing.FOOD to R.string.guide_thing_food,
            Thing.TV to R.string.guide_thing_tv,
            Thing.LAPTOP to R.string.guide_thing_laptop,
            Thing.MOUSE to R.string.guide_thing_mouse,
            Thing.REMOTE to R.string.guide_thing_remote,
            Thing.KEYBOARD to R.string.guide_thing_keyboard,
            Thing.PHONE to R.string.guide_thing_phone,
            Thing.MICROWAVE to R.string.guide_thing_microwave,
            Thing.OVEN to R.string.guide_thing_oven,
            Thing.TOASTER to R.string.guide_thing_toaster,
            Thing.SINK to R.string.guide_thing_sink,
            Thing.BOOK to R.string.guide_thing_book,
            Thing.CLOCK to R.string.guide_thing_clock,
            Thing.VASE to R.string.guide_thing_vase,
            Thing.TOY to R.string.guide_thing_toy,
            Thing.SCISSORS to R.string.guide_thing_scissors,
            Thing.HAIR_DRYER to R.string.guide_thing_hair_dryer,
            Thing.TOOTHBRUSH to R.string.guide_thing_toothbrush,
            Thing.TEXT to R.string.guide_thing_text
        )
    }
}
