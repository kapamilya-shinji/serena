package com.kapamilya.serena.guide.core

/** How much the caller wants to hear. The host app picks one; the library never decides for the user. */
enum class ReadingLevel {
    /** People only. */
    PEOPLE,
    /** People, and now and then one short line about the background. */
    PEOPLE_AND_BACKGROUND,
    /** Things a walking person could run into, or that matter for the way ahead. */
    IMPORTANT,
    /** Everything the camera recognises, writing included. */
    ALL
}

/**
 * Everything the guide has a name for.
 *
 * @param heightM usual height in metres, used only for a rough near/far guess; null when it varies too much.
 * @param weight how much it matters to someone walking (3 = moving and dangerous, 2 = solid or a level change,
 *   1 = good to know, 0 = only read at [ReadingLevel.ALL]).
 * @param moving forgotten quickly once out of view, because it will not stay where it was.
 * @param onGround usually stands on the floor, so the point where it meets the floor tells how far it is.
 * @param unsure the models confuse it often (see docs/serena-guide.md); phrases say "looks like".
 */
enum class Thing(
    val heightM: Float?,
    val weight: Int,
    val moving: Boolean = false,
    val onGround: Boolean = true,
    val unsure: Boolean = false
) {
    PERSON(1.6f, 3, moving = true),
    BICYCLE(1.05f, 3, moving = true),
    MOTORCYCLE(1.2f, 3, moving = true),
    CAR(1.5f, 3, moving = true),
    BUS(3.0f, 3, moving = true),
    TRUCK(2.7f, 3, moving = true),
    TRAIN(3.6f, 3, moving = true),
    WHEELCHAIR(0.95f, 2, moving = true),
    DOG(0.5f, 2, moving = true),
    CAT(0.3f, 1, moving = true),
    BIRD(null, 0, moving = true, onGround = false),
    ANIMAL(null, 2, moving = true),

    STAIRS(null, 3, unsure = true),
    PLATFORM(null, 3, unsure = true),
    RAILWAY(null, 3, unsure = true),
    WATER(null, 3, unsure = true),
    ROAD(null, 2, unsure = true),
    DOOR(2.0f, 2, unsure = true),
    POLE(null, 2, unsure = true),
    BIN(0.9f, 2, unsure = true),
    LADDER(null, 2, unsure = true),
    FIRE_HYDRANT(0.8f, 2),
    PARKING_METER(1.3f, 2),
    BENCH(0.85f, 2),
    CHAIR(0.9f, 2),
    SOFA(0.85f, 2),
    BED(0.6f, 2),
    TABLE(0.75f, 2),
    PLANT(0.6f, 1),
    REFRIGERATOR(1.7f, 1),
    TOILET(0.75f, 1),
    SUITCASE(0.65f, 2),
    FENCE(null, 2, unsure = true),
    WALL(null, 1, unsure = true),
    TREE(null, 1),

    PAVEMENT(null, 1, unsure = true),
    WINDOW(null, 0, onGround = false, unsure = true),
    SHELF(null, 1, unsure = true),
    COUNTER(null, 1, unsure = true),
    CABINET(null, 1, unsure = true),
    CURTAIN(null, 0, unsure = true),
    MIRROR(null, 0, onGround = false, unsure = true),
    LIGHT(null, 0, onGround = false, unsure = true),
    BUILDING(null, 0, unsure = true),
    BRIDGE(null, 1, unsure = true),
    TENT(null, 0, unsure = true),
    GRASS(null, 0),
    SAND(null, 0, unsure = true),
    SNOW(null, 1, unsure = true),
    GRAVEL(null, 1, unsure = true),

    TRAFFIC_LIGHT(null, 0, onGround = false),
    STOP_SIGN(null, 1, onGround = false),
    BOAT(null, 0),
    AIRPLANE(null, 0, onGround = false),
    BACKPACK(0.45f, 0),
    BAG(0.3f, 0),
    UMBRELLA(null, 1, onGround = false),
    BALL(0.22f, 0),
    SPORTS_GOODS(null, 0),
    BOTTLE(0.24f, 0, onGround = false),
    CUP(0.11f, 0, onGround = false),
    CUTLERY(null, 0, onGround = false),
    BOWL(null, 0, onGround = false),
    FOOD(null, 0, onGround = false),
    TV(0.6f, 0, onGround = false),
    LAPTOP(0.24f, 0, onGround = false),
    MOUSE(null, 0, onGround = false),
    REMOTE(null, 0, onGround = false),
    KEYBOARD(null, 0, onGround = false),
    PHONE(0.15f, 0, onGround = false),
    MICROWAVE(0.3f, 0, onGround = false),
    OVEN(null, 0),
    TOASTER(0.2f, 0, onGround = false),
    SINK(null, 0, onGround = false),
    BOOK(null, 0, onGround = false),
    CLOCK(0.3f, 0, onGround = false),
    VASE(0.3f, 0, onGround = false),
    TOY(null, 0, onGround = false),
    SCISSORS(null, 0, onGround = false),
    HAIR_DRYER(null, 0, onGround = false),
    TOOTHBRUSH(null, 0, onGround = false),

    /** Writing on a sign, a shop front or a door; the words are in [Sighting.text]. */
    TEXT(null, 1, onGround = false);

    /** Something a body could bump into (writing, open ground and hanging lights are not). */
    val solid: Boolean
        get() = weight >= 1 && this !in FLAT && this != TEXT

    companion object {
        /** Areas of ground or water: they are "entered", not bumped into. */
        val FLAT = setOf(ROAD, PAVEMENT, PLATFORM, RAILWAY, WATER, GRASS, SAND, SNOW, GRAVEL, BRIDGE)

        /** What the fast detector returns, in the order of its outputs: 80 COCO classes, then the ones added for the guide. */
        val DETECTOR: Array<Thing?> = arrayOf(
            PERSON, BICYCLE, CAR, MOTORCYCLE, AIRPLANE, BUS, TRAIN, TRUCK, BOAT, TRAFFIC_LIGHT,
            FIRE_HYDRANT, STOP_SIGN, PARKING_METER, BENCH, BIRD, CAT, DOG, ANIMAL, ANIMAL, ANIMAL,
            ANIMAL, ANIMAL, ANIMAL, ANIMAL, BACKPACK, UMBRELLA, BAG, null, SUITCASE, SPORTS_GOODS,
            SPORTS_GOODS, SPORTS_GOODS, BALL, SPORTS_GOODS, SPORTS_GOODS, SPORTS_GOODS, SPORTS_GOODS, SPORTS_GOODS, SPORTS_GOODS, BOTTLE,
            CUP, CUP, CUTLERY, CUTLERY, CUTLERY, BOWL, FOOD, FOOD, FOOD, FOOD,
            FOOD, FOOD, FOOD, FOOD, FOOD, FOOD, CHAIR, SOFA, PLANT, BED,
            TABLE, TOILET, TV, LAPTOP, MOUSE, REMOTE, KEYBOARD, PHONE, MICROWAVE, OVEN,
            TOASTER, SINK, REFRIGERATOR, BOOK, CLOCK, VASE, SCISSORS, TOY, HAIR_DRYER, TOOTHBRUSH,
            STAIRS, DOOR, POLE, BIN, WHEELCHAIR, LADDER
        )

        /**
         * What the scene model returns, in the order of its 133 COCO panoptic classes. Movable objects are null
         * here because the fast detector already reports them more often and more precisely.
         */
        val SCENE: Array<Thing?> = arrayOfNulls<Thing>(133).also { a ->
            a[82] = BRIDGE; a[84] = COUNTER; a[85] = CURTAIN; a[86] = DOOR
            a[90] = GRAVEL; a[91] = BUILDING; a[92] = LIGHT; a[93] = MIRROR; a[96] = PLATFORM
            a[98] = RAILWAY; a[99] = WATER; a[100] = ROAD; a[102] = SAND; a[103] = WATER
            a[104] = SHELF; a[105] = SNOW; a[106] = STAIRS; a[107] = TENT
            a[109] = WALL; a[110] = WALL; a[111] = WALL; a[112] = WALL; a[113] = WATER
            a[114] = WINDOW; a[115] = WINDOW; a[116] = TREE; a[117] = FENCE
            a[120] = CABINET; a[121] = TABLE; a[123] = PAVEMENT; a[125] = GRASS
            a[129] = BUILDING; a[131] = WALL
        }
    }
}
