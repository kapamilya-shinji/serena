package com.kapamilya.serena.guide.core

/** Several of the same thing on the same side are said once ("3 people ahead"). */
data class Group(val sightings: List<Sighting>) {
    val first: Sighting get() = sightings.first()
    val count: Int get() = sightings.size
}

/** One thing to say. The host turns it into words, or uses GuidePhrases. */
sealed class Announcement {
    /** May cut off what is being said. */
    abstract val urgent: Boolean

    data class Things(val groups: List<Group>, override val urgent: Boolean) : Announcement()
    /** One short line about the background, most prominent first. */
    data class Background(val things: List<Thing>) : Announcement() { override val urgent = false }
}

/**
 * Chooses what is worth saying next. It is asked again each time the voice is free, and always answers from what
 * is around right now, so nothing old piles up in a queue.
 */
class Narrator(var level: ReadingLevel = ReadingLevel.IMPORTANT) {

    private class Said(var ms: Long, var direction: Direction, var nearness: Int, var collision: Collision)

    private val said = HashMap<Long, Said>()
    private val saidText = ArrayList<Pair<Long, String>>()
    private var backgroundMs = NEVER
    private var background: Set<Thing> = emptySet()

    fun reset() { said.clear(); saidText.clear(); backgroundMs = NEVER; background = emptySet() }

    /** @return the next thing to say, or null. Marks it as said. */
    fun next(now: Long, all: List<Sighting>): Announcement? {
        said.entries.removeAll { now - it.value.ms > 120_000 }
        saidText.removeAll { now - it.first > 60_000 }
        val current = all.filter { it.inView && wanted(it) }

        val danger = current.filter { it.collision != Collision.NONE && dueAsDanger(it, now) }
        if (danger.isNotEmpty()) return things(danger, now, urgent = true)

        val due = current.filter { due(it, now) }
        if (due.isNotEmpty()) return things(due, now, urgent = false)

        if (level == ReadingLevel.PEOPLE_AND_BACKGROUND && now - backgroundMs > 20_000) {
            val top = background(all)
            if (top.isNotEmpty() && top.toSet() != background) {
                backgroundMs = now; background = top.toSet()
                return Announcement.Background(top)
            }
        }
        return null
    }

    /** What [level] lets through. */
    fun wanted(s: Sighting): Boolean = when (level) {
        ReadingLevel.PEOPLE, ReadingLevel.PEOPLE_AND_BACKGROUND -> s.thing == Thing.PERSON
        ReadingLevel.IMPORTANT -> when {
            s.collision != Collision.NONE -> true
            // Only that there is one: its colour is never said, by anyone (Shinji's decision).
            s.thing == Thing.TRAFFIC_LIGHT -> true
            s.thing.weight >= 3 -> s.nearness == null || s.nearness != Nearness.FAR
            s.thing.weight == 2 -> s.nearness == Nearness.AT_HAND || s.nearness == Nearness.NEAR || s.thing == Thing.DOOR
            else -> false
        }
        ReadingLevel.ALL -> true
    }

    private fun things(l: List<Sighting>, now: Long, urgent: Boolean): Announcement {
        // Same thing, same side, same closeness: one group. Writing is never merged.
        val groups = l.groupBy { listOf(it.thing, it.direction, it.nearness, if (it.thing == Thing.TEXT) it.id else 0L) }
            .values.map { Group(it) }.take(if (urgent) 2 else 3)
        for (g in groups) for (s in g.sightings) {
            said[s.id] = Said(now, s.direction, s.nearness?.ordinal ?: NO_NEARNESS, s.collision)
            if (s.text != null) saidText.add(now to s.text)
        }
        return Announcement.Things(groups, urgent)
    }

    private fun dueAsDanger(s: Sighting, now: Long): Boolean {
        val p = said[s.id] ?: return true
        if (s.collision.ordinal > p.collision.ordinal) return true
        return now - p.ms > 6_000
    }

    private fun due(s: Sighting, now: Long): Boolean {
        if (s.thing == Thing.TEXT) {
            val t = s.text ?: return false
            return saidText.none { Surroundings.similar(it.second, t) }
        }
        val p = said[s.id] ?: return true
        val age = now - p.ms
        val near = s.nearness?.ordinal ?: NO_NEARNESS
        if (near < p.nearness && age > 2_500) return true
        if (s.direction != p.direction && age > 6_000 && s.thing.weight >= 1) return true
        return false
    }

    private fun background(all: List<Sighting>): List<Thing> =
        all.filter { it.inView && it.thing != Thing.PERSON && it.thing != Thing.TEXT }
            .sortedByDescending { it.halfWidthDeg * it.confidence * (if (it.thing.unsure) 0.7f else 1f) }
            .map { it.thing }.distinct().take(3)

    private companion object {
        const val NEVER = Long.MIN_VALUE / 2
        const val NO_NEARNESS = 9
    }
}
