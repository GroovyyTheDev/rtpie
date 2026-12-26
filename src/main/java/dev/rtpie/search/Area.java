package dev.rtpie.search;

import dev.rtpie.config.SearchRules;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.jetbrains.annotations.Nullable;

import java.util.random.RandomGenerator;

/** The part of a world to search: a square or circular ring around a centre, between two heights. */
record Area(boolean circle, int centerX, int centerZ, int minRadius, int maxRadius, int minY, int maxY, boolean caves) {

    record Point(int x, int z) {
    }

    /** @param player where the player stands, used when the centre is the player */
    static Area of(World world, SearchRules rules, @Nullable Location player) {
        WorldBorder border = world.getWorldBorder();
        Location spawn = world.getSpawnLocation();
        int x = spawn.getBlockX();
        int z = spawn.getBlockZ();
        switch (rules.center()) {
            case POINT -> {
                x = rules.centerX();
                z = rules.centerZ();
            }
            case BORDER -> {
                x = border.getCenter().getBlockX();
                z = border.getCenter().getBlockZ();
            }
            case PLAYER -> {
                if (player != null && world.equals(player.getWorld())) {
                    x = player.getBlockX();
                    z = player.getBlockZ();
                }
            }
            case SPAWN -> { }
        }

        // nothing further away than this can be inside the border
        double reach = border.getSize() / 2 + Math.max(Math.abs(border.getCenter().getX() - x), Math.abs(border.getCenter().getZ() - z));
        int max = (int) Math.max(1, Math.min(rules.maxRadius(), reach));
        int min = rules.minRadius() < max ? rules.minRadius() : 0;

        boolean nether = world.getEnvironment() == World.Environment.NETHER;
        boolean caves = rules.inCaves(world.getEnvironment());
        // the nether is mostly lava below 32, and has a bedrock roof at its logical height
        int lowest = !caves ? world.getMinHeight() : nether ? 32 : world.getMinHeight() + 8;
        int highest = !caves ? world.getMaxHeight() - 2 : nether ? world.getMinHeight() + world.getLogicalHeight() - 8 : world.getSeaLevel();
        int minY = rules.minY() == null ? lowest : Math.max(world.getMinHeight() + 1, rules.minY());
        int maxY = rules.maxY() == null ? highest : Math.min(world.getMaxHeight() - 2, rules.maxY());
        // "max: 30" in the nether: what the owner wrote counts, not the height that was worked out
        if (minY > maxY && rules.minY() == null) minY = world.getMinHeight() + 1;
        if (minY > maxY && rules.maxY() == null) maxY = world.getMaxHeight() - 2;
        if (minY > maxY) {
            minY = lowest;
            maxY = highest;
        }
        return new Area(rules.shape() == SearchRules.Shape.CIRCLE, x, z, min, max, minY, maxY, caves);
    }

    /** A random point, with the same chance for every block in the area. */
    Point random(RandomGenerator random) {
        // rings further out are longer, so they have to be more likely
        double min = minRadius;
        double max = maxRadius;
        double distance = Math.sqrt(min * min + random.nextDouble() * (max * max - min * min));
        double x;
        double z;
        if (circle) {
            double angle = random.nextDouble() * 2 * Math.PI;
            x = Math.cos(angle) * distance;
            z = Math.sin(angle) * distance;
        } else {
            double along = (random.nextDouble() * 2 - 1) * distance;
            int side = random.nextInt(4);
            double across = side < 2 ? distance : -distance;
            x = side % 2 == 0 ? along : across;
            z = side % 2 == 0 ? across : along;
        }
        return new Point((int) Math.round(centerX + x), (int) Math.round(centerZ + z));
    }

    boolean contains(int x, int z) {
        long dx = Math.abs((long) x - centerX);
        long dz = Math.abs((long) z - centerZ);
        double distance = circle ? Math.sqrt(dx * dx + dz * dz) : Math.max(dx, dz);
        return distance >= minRadius - 1 && distance <= maxRadius + 1;
    }
}
