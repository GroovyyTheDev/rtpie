package dev.rtpie.search;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.config.SearchRules;
import dev.rtpie.hooks.Claims;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Finds safe spots.
 * <p>
 * Generating a chunk costs thousands of times more than looking at one, so a search is built around needing few of them:
 * points in an ocean or an unwanted biome are thrown away by asking the world generator what will be there, and a chunk
 * that was generated is looked at in several places before the next one is.
 * <p>
 * Chunks are loaded by the server's worker threads. Blocks are only read by the thread that owns the chunk.
 */
public final class SpotFinder {

    /** Why a place was not used. */
    public enum Miss {
        BORDER("outside the world border"),
        BIOME("wrong biome"),
        HEIGHT("above or below the allowed height"),
        UNSAFE("no safe ground"),
        CLAIMED("inside a claim");

        public final String text;

        Miss(String text) {
            this.text = text;
        }
    }

    /**
     * @param spot   the block to stand in, or null if there was none
     * @param chunks how many chunks were loaded
     * @param misses how many places were turned down, and why
     */
    public record Result(@Nullable Location spot, int chunks, Map<Miss, Integer> misses) {
    }

    private static final int MAX_CHUNKS = 32;
    private static final int MAX_POINTS = 32;
    /** Every fourth block in both directions: 16 columns in a chunk. */
    private static final int STEP = 4;

    private static final Set<Material> ALWAYS_UNSAFE = EnumSet.of(Material.LAVA, Material.WATER, Material.BUBBLE_COLUMN,
            Material.SEAGRASS, Material.TALL_SEAGRASS, Material.KELP, Material.KELP_PLANT, Material.FIRE, Material.SOUL_FIRE,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.CACTUS, Material.MAGMA_BLOCK, Material.SWEET_BERRY_BUSH,
            Material.POWDER_SNOW, Material.COBWEB, Material.WITHER_ROSE, Material.POINTED_DRIPSTONE, Material.CAVE_VINES,
            Material.CAVE_VINES_PLANT, Material.TRIPWIRE, Material.NETHER_PORTAL, Material.END_PORTAL, Material.END_GATEWAY,
            Material.BEDROCK);

    private final RTPiePlugin plugin;
    private final Claims claims;
    private volatile Set<Material> unsafe = ALWAYS_UNSAFE;

    public SpotFinder(RTPiePlugin plugin, Claims claims) {
        this.plugin = plugin;
        this.claims = claims;
    }

    public void reload() {
        Set<Material> blocks = EnumSet.copyOf(ALWAYS_UNSAFE);
        for (Tag<Material> tag : java.util.List.of(Tag.LEAVES, Tag.FENCES, Tag.WALLS)) blocks.addAll(tag.getValues());
        blocks.addAll(plugin.config().unsafeBlocks);
        unsafe = blocks;
    }

    /**
     * Looks for a spot. Can be called on any thread; the result can arrive on any thread.
     *
     * @param player where the player stands, for rules that use it as the centre
     * @param urgent someone is waiting for it, so its chunks go before others
     */
    public CompletableFuture<Result> find(World world, SearchRules rules, @Nullable Location player, boolean urgent) {
        Search search = new Search(world, rules, Area.of(world, rules, player), urgent);
        search.next();
        return search.result;
    }

    /** The area these rules give in this world, in words. */
    public String describeArea(World world, SearchRules rules, @Nullable Location player) {
        Area area = Area.of(world, rules, player);
        return (area.circle() ? "circle" : "square") + " around " + area.centerX() + " " + area.centerZ() + ", " + area.minRadius() + " to "
                + area.maxRadius() + " blocks away, " + (area.caves() ? "in caves" : "on the surface") + " from y " + area.minY() + " to " + area.maxY();
    }

    /** Looks at a spot again that was found earlier: the ground may have changed or been claimed. */
    public CompletableFuture<Boolean> isStillSafe(Location spot) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        World world = spot.getWorld();
        int x = spot.getBlockX();
        int y = spot.getBlockY();
        int z = spot.getBlockZ();
        withChunk(world, x >> 4, z >> 4, true, result, () -> result.complete(world.getWorldBorder().isInside(spot)
                && isSafe(world, x, y, z) && !isClaimed(spot)));
        return result;
    }

    private final class Search {
        final World world;
        final SearchRules rules;
        final Area area;
        final boolean urgent;
        final CompletableFuture<Result> result = new CompletableFuture<>();
        final Map<Miss, Integer> misses = new EnumMap<>(Miss.class);
        int chunks = 0;

        Search(World world, SearchRules rules, Area area, boolean urgent) {
            this.world = world;
            this.rules = rules;
            this.area = area;
            this.urgent = urgent;
        }

        void next() {
            Area.Point point = chunks < MAX_CHUNKS ? pick() : null;
            if (point == null) {
                result.complete(new Result(null, chunks, misses));
                return;
            }
            chunks++;
            withChunk(world, point.x() >> 4, point.z() >> 4, urgent, result, () -> {
                Location spot = lookAround(point);
                if (spot != null) result.complete(new Result(spot, chunks, misses));
                else next();
            });
        }

        /**
         * A random point worth loading a chunk for. The biome comes from the world generator, which is a guess for worlds
         * that were not made by it, so when it dislikes every point the last one is tried anyway.
         */
        private @Nullable Area.Point pick() {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            // high up, because a cave biome can lie below the surface that players land on
            int y = area.caves() ? (area.minY() + area.maxY()) / 2 : world.getMaxHeight() - 1;
            Area.Point last = null;
            for (int i = 0; i < MAX_POINTS; i++) {
                Area.Point point = area.random(random);
                if (!isInsideBorder(point.x(), point.z())) {
                    miss(Miss.BORDER);
                    continue;
                }
                last = point;
                NamespacedKey biome = world.getComputedBiome(point.x(), y, point.z()).getKey();
                if (isWanted(biome) && (area.caves() || !isMostlyUnsafe(biome))) return point;
                miss(Miss.BIOME);
            }
            return last;
        }

        /** Tries the point, and then other places in the same chunk. */
        private @Nullable Location lookAround(Area.Point point) {
            int chunkX = point.x() >> 4 << 4;
            int chunkZ = point.z() >> 4 << 4;
            for (int dx = 0; dx < 16; dx += STEP) {
                for (int dz = 0; dz < 16; dz += STEP) {
                    int x = chunkX + (point.x() + dx & 15);
                    int z = chunkZ + (point.z() + dz & 15);
                    if (!area.contains(x, z)) continue;
                    if (!isInsideBorder(x, z)) {
                        miss(Miss.BORDER);
                        continue;
                    }
                    int y = findHeight(x, z);
                    if (y == Integer.MIN_VALUE) continue;
                    if (!isWanted(world.getBiome(x, y, z).getKey())) {
                        miss(Miss.BIOME);
                        continue;
                    }
                    Location spot = new Location(world, x + 0.5, y, z + 0.5);
                    if (isClaimed(spot)) {
                        miss(Miss.CLAIMED);
                        return null; // the rest of the chunk most likely is too
                    }
                    return spot;
                }
            }
            return null;
        }

        private int findHeight(int x, int z) {
            if (!area.caves()) {
                int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1;
                if (y < area.minY() || y > area.maxY()) {
                    miss(Miss.HEIGHT);
                } else if (isSafe(world, x, y, z)) {
                    return y;
                } else {
                    miss(Miss.UNSAFE);
                }
                return Integer.MIN_VALUE;
            }
            // from a random height, so players do not all end up on the lowest floor
            int span = area.maxY() - area.minY() + 1;
            int start = ThreadLocalRandom.current().nextInt(span);
            for (int i = 0; i < span; i++) {
                int y = area.minY() + (start + i) % span;
                if (isSafe(world, x, y, z)) return y;
            }
            miss(Miss.UNSAFE);
            return Integer.MIN_VALUE;
        }

        private boolean isWanted(NamespacedKey biome) {
            return (rules.allowedBiomes().isEmpty() || rules.allowedBiomes().contains(biome)) && !rules.blockedBiomes().contains(biome);
        }

        /** Water, or the empty space between the outer islands of the End. By name, so it covers biomes from data packs. */
        private boolean isMostlyUnsafe(NamespacedKey biome) {
            String name = biome.getKey();
            return (name.endsWith("ocean") || name.endsWith("river") || name.equals("small_end_islands") || name.equals("the_void"))
                    && !rules.allowedBiomes().contains(biome);
        }

        private boolean isInsideBorder(int x, int z) {
            return world.getWorldBorder().isInside(new Location(world, x + 0.5, 0, z + 0.5));
        }

        private void miss(Miss reason) {
            misses.merge(reason, 1, Integer::sum);
        }
    }

    /**
     * Loads a chunk without holding up the server, and runs the task on the thread that owns it. If anything goes wrong
     * the future fails, so nobody waits for ever.
     */
    private void withChunk(World world, int x, int z, boolean urgent, CompletableFuture<?> result, Runnable task) {
        world.getChunkAtAsync(x, z, true, urgent).whenComplete((chunk, error) -> {
            Runnable guarded = () -> {
                try {
                    task.run();
                } catch (Throwable problem) {
                    result.completeExceptionally(problem);
                }
            };
            if (error != null) result.completeExceptionally(error);
            else if (Bukkit.isOwnedByCurrentRegion(world, x, z)) guarded.run();
            else if (plugin.isEnabled()) Bukkit.getRegionScheduler().execute(plugin, world, x, z, guarded);
        });
    }

    private boolean isClaimed(Location spot) {
        return plugin.config().avoidClaims && claims.isClaimed(spot);
    }

    /** Solid ground, and two free blocks above it. */
    private boolean isSafe(World world, int x, int y, int z) {
        if (!isFree(world, x, y, z)) return false;
        Material ground = world.getType(x, y - 1, z);
        return ground.isSolid() && !unsafe.contains(ground) && isFree(world, x, y + 1, z);
    }

    private boolean isFree(World world, int x, int y, int z) {
        Material type = world.getType(x, y, z);
        if (type.isAir()) return true;
        if (type.isOccluding() || unsafe.contains(type)) return false;
        return world.getBlockAt(x, y, z).isPassable(); // depends on more than the type: thin snow is, deep snow is not
    }
}
