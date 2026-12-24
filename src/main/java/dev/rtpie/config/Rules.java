package dev.rtpie.config;

import java.util.List;

/**
 * What applies to one teleport. Immutable, and worked out once when the files are loaded.
 *
 * @param search    where to look for a spot; players whose rules only differ in the rest share the same ready spots
 * @param cooldown  seconds between two teleports
 * @param delay     seconds to stand still before the teleport
 * @param freeFall  how many blocks above the spot the player arrives, 0 for on the ground
 * @param commands  run by the console afterwards
 */
public record Rules(SearchRules search, int cooldown, int delay, double cost, int freeFall, List<String> commands) {

    public static final Rules DEFAULT = new Rules(SearchRules.DEFAULT, 300, 3, 0, 0, List.of());

    static final List<String> KEYS = List.of("shape", "center", "radius", "y", "search", "cooldown", "delay", "cost",
            "free-fall", "allowed-biomes", "blocked-biomes", "commands");

    /** These rules, with everything the section sets changed. */
    Rules with(Reader section) {
        return new Rules(
                search.with(section),
                section.whole("cooldown", cooldown, 0, 365 * 24 * 60 * 60),
                section.whole("delay", delay, 0, 3600),
                section.number("cost", cost, 0, 1e15),
                section.whole("free-fall", freeFall, 0, 1000),
                section.has("commands") ? List.copyOf(section.texts("commands")) : commands);
    }
}
