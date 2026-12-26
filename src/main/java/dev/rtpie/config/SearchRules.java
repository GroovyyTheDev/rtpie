package dev.rtpie.config;

import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.TreeSet;

/**
 * Where to look for a spot.
 *
 * @param centerX,centerZ only used with {@link Center#POINT}
 * @param minY,maxY       null to work it out from the world
 */
public record SearchRules(Shape shape, Center center, int centerX, int centerZ, int minRadius, int maxRadius,
                          @Nullable Integer minY, @Nullable Integer maxY, Mode mode,
                          Set<NamespacedKey> allowedBiomes, Set<NamespacedKey> blockedBiomes) {

    public enum Shape { SQUARE, CIRCLE }

    public enum Center { SPAWN, BORDER, PLAYER, POINT }

    /** AUTO is caves in the nether and the surface everywhere else. */
    public enum Mode { AUTO, SURFACE, CAVE }

    static final int MAX_RADIUS = 29_999_984;

    public static final SearchRules DEFAULT = new SearchRules(Shape.SQUARE, Center.SPAWN, 0, 0, 250, 5000,
            null, null, Mode.AUTO, Set.of(), Set.of());

    /** Spots that depend on where the player stands cannot be found in advance. */
    public boolean followsPlayer() {
        return center == Center.PLAYER;
    }

    public boolean inCaves(World.Environment environment) {
        return mode == Mode.CAVE || (mode == Mode.AUTO && environment == World.Environment.NETHER);
    }

    /** Whether players may land in this biome. */
    public boolean wants(NamespacedKey biome) {
        return (allowedBiomes.isEmpty() || allowedBiomes.contains(biome)) && !blockedBiomes.contains(biome);
    }

    /** The same area, but only this biome. */
    public SearchRules onlyIn(NamespacedKey biome) {
        return new SearchRules(shape, center, centerX, centerZ, minRadius, maxRadius, minY, maxY, mode, Set.of(biome), blockedBiomes);
    }

    /** What {@link #wants} depends on, always written the same way. */
    public String describe() {
        return mode + " " + new TreeSet<>(allowedBiomes.stream().map(NamespacedKey::toString).toList())
                + " " + new TreeSet<>(blockedBiomes.stream().map(NamespacedKey::toString).toList());
    }

    SearchRules with(Reader section) {
        Center newCenter = center;
        int x = centerX;
        int z = centerZ;
        if (section.hasSection("center")) {
            newCenter = Center.POINT;
            x = section.whole("center.x", 0, -MAX_RADIUS, MAX_RADIUS);
            z = section.whole("center.z", 0, -MAX_RADIUS, MAX_RADIUS);
        } else if (section.has("center")) {
            newCenter = section.choice("center", center, Center.SPAWN, Center.BORDER, Center.PLAYER);
        }

        if (section.hasSection("center")) section.onlyKnows("center", "x", "z");
        section.onlyKnows("radius", "min", "max");
        section.onlyKnows("y", "min", "max");
        int min = section.whole("radius.min", minRadius, 0, MAX_RADIUS);
        int max = section.whole("radius.max", maxRadius, 1, MAX_RADIUS);
        if (min >= max) {
            // a world that only lowers the maximum below the default minimum is not a mistake
            if (section.has("radius.min")) section.problem("radius", "min (" + min + ") is not below max (" + max + "), using 0 to " + max);
            min = 0;
        }

        Integer lowest = section.wholeOrAuto("y.min", minY);
        Integer highest = section.wholeOrAuto("y.max", maxY);
        if (lowest != null && highest != null && lowest > highest) {
            section.problem("y", "min (" + lowest + ") is above max (" + highest + "), using auto for both");
            lowest = null;
            highest = null;
        }

        return new SearchRules(section.choice("shape", shape, Shape.values()), newCenter, x, z, min, max,
                lowest, highest,
                section.choice("search", mode, Mode.values()),
                section.biomes("allowed-biomes", allowedBiomes), section.biomes("blocked-biomes", blockedBiomes));
    }
}
