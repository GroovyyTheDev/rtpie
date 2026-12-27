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
import org.bukkit.generator.BiomeProvider;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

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
     * @param land   the land around the spot, or null if it is not generated yet
     */
    public record Result(@Nullable Location spot, int chunks, Map<Miss, Integer> misses, @Nullable Land land) {
    }

    /** More searches than this at once only slow each other down, so the others wait for their turn. */
    private static final int MAX_SEARCHES = Math.max(4, Runtime.getRuntime().availableProcessors());
    private static final int SECONDS_TO_SEARCH = 60;
    private static final int MAX_CHUNKS = 32;
    private static final int MAX_POINTS = 32;
    /** When a player asks for one biome. The rarest ones are at 3 in 10,000 places, and looking at 10,000 takes 0.1 s. */
    private static final int MAX_BIOME_POINTS = 10_000;
    /** How far below the surface a cave starts. */
    private static final int ROCK_ABOVE = 8;
    /** Every fourth block in both directions: 16 columns in a chunk. */
    private static final int STEP = 4;
    /** A teleport waits for all chunks up to this many blocks away. Further inside a chunk, that is only the one. */
    private static final int TELEPORT_MARGIN = 3;
    /** How many chunks in each direction are generated around a ready spot. */
    private static final int LAND_AROUND = 3;
    /**
     * Where on that land others can land, in chunks from the spot and not at the edge. The corners are first, because they
     * are the farthest apart: the ones between them are only for groups that are larger than that.
     */
    private static final int[][] OTHERS_AT = {{-2, -2}, {2, 2}, {-2, 2}, {2, -2}, {-2, 0}, {2, 0}, {0, -2}, {0, 2}};
    /** They lie below others, so a search on the surface never lands in them. */
    private static final Set<String> CAVE_BIOMES = Set.of("lush_caves", "dripstone_caves", "deep_dark", "sulfur_caves");
    /** The air above it makes players sick. By name, because 1.21 does not have it. */
    private static final String SULFUR = "POTENT_SULFUR";

    private static final Set<Material> ALWAYS_UNSAFE = EnumSet.of(Material.LAVA, Material.WATER, Material.BUBBLE_COLUMN,
            Material.SEAGRASS, Material.TALL_SEAGRASS, Material.KELP, Material.KELP_PLANT, Material.FIRE, Material.SOUL_FIRE,
            Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.CACTUS, Material.MAGMA_BLOCK, Material.SWEET_BERRY_BUSH,
            Material.POWDER_SNOW, Material.COBWEB, Material.WITHER_ROSE, Material.POINTED_DRIPSTONE, Material.CAVE_VINES,
            Material.CAVE_VINES_PLANT, Material.TRIPWIRE, Material.NETHER_PORTAL, Material.END_PORTAL, Material.END_GATEWAY,
            Material.BEDROCK);

    private final RTPiePlugin plugin;
    private final Claims claims;
    private final Queue<Search> waiting = new ConcurrentLinkedQueue<>();
    private final AtomicInteger running = new AtomicInteger();
    private volatile Set<Material> unsafe = ALWAYS_UNSAFE;

    public SpotFinder(RTPiePlugin plugin, Claims claims) {
        this.plugin = plugin;
        this.claims = claims;
    }

    public void reload() {
        Set<Material> blocks = EnumSet.copyOf(ALWAYS_UNSAFE);
        for (Tag<Material> tag : List.of(Tag.LEAVES, Tag.FENCES, Tag.WALLS)) blocks.addAll(tag.getValues());
        blocks.addAll(plugin.config().unsafeBlocks);
        Material sulfur = Material.getMaterial(SULFUR);
        if (sulfur != null) blocks.add(sulfur);
        unsafe = blocks;
    }

    /**
     * Looks for a spot. Can be called on any thread; the result can arrive on any thread. Whoever does not need the
     * result any more can cancel it, and the search stops.
     *
     * @param player where the player stands, for rules that use it as the centre
     * @param urgent someone is waiting for it, so its chunks go before others
     */
    public CompletableFuture<Result> find(World world, SearchRules rules, @Nullable Location player, boolean urgent) {
        return start(new Search(world, rules, Area.of(world, rules, player), urgent, false));
    }

    /**
     * Looks for a spot in one biome. The world generator has the last word on where that is: without a place that it
     * likes, no chunk is generated.
     */
    public CompletableFuture<Result> findBiome(World world, SearchRules rules, NamespacedKey biome, @Nullable Location player) {
        SearchRules only = rules.onlyIn(biome);
        return start(new Search(world, only, Area.of(world, only, player), true, true));
    }

    /** Searches in the background do not count: there are never more than two, and nobody waits for them. */
    private CompletableFuture<Result> start(Search search) {
        if (search.urgent) {
            waiting.add(search);
            startWaiting();
        } else {
            search.start();
        }
        return search.result;
    }

    private void startWaiting() {
        while (!waiting.isEmpty()) {
            if (running.incrementAndGet() > MAX_SEARCHES) {
                running.decrementAndGet();
                return;
            }
            Search search = waiting.poll();
            if (search == null || search.result.isDone()) {
                running.decrementAndGet();
                continue;
            }
            search.result.whenComplete((result, error) -> {
                running.decrementAndGet();
                startWaiting();
            });
            search.start();
        }
    }

    /** The biomes that {@link #findBiome} can find with these rules. */
    public List<NamespacedKey> biomes(World world, SearchRules rules) {
        BiomeProvider provider = world.getBiomeProvider() != null ? world.getBiomeProvider() : world.vanillaBiomeProvider();
        boolean caves = rules.inCaves(world.getEnvironment());
        return provider.getBiomes(world).stream().map(biome -> biome.getKey())
                .filter(biome -> rules.wants(biome) && (caves || !isMostlyUnsafe(biome) && !CAVE_BIOMES.contains(biome.getKey())))
                .toList();
    }

    /** Water, or the empty space between the outer islands of the End. By name, so it covers biomes from data packs. */
    private static boolean isMostlyUnsafe(NamespacedKey biome) {
        String name = biome.getKey();
        return name.endsWith("ocean") || name.endsWith("river") || name.equals("small_end_islands") || name.equals("the_void");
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

    /**
     * Generates the land around a spot, so whoever lands there sees it right away. Only for the background: other chunks
     * go first. It ends without an error if a chunk cannot be generated, because the spot is as good without them.
     */
    public CompletableFuture<Land> generateAround(Location spot, SearchRules rules) {
        CompletableFuture<Void> generated = loadAround(spot, LAND_AROUND, false);
        List<Location> others = new ArrayList<>();
        if (!plugin.config().shareLand) return generated.thenApply(done -> new Land(spot, others));
        for (int[] at : OTHERS_AT) {
            generated = generated.thenCompose(done -> new Search(spot.getWorld(), rules, Area.of(spot.getWorld(), rules, null), false, false)
                    .lookAt((spot.getBlockX() >> 4) + at[0], (spot.getBlockZ() >> 4) + at[1])).thenAccept(other -> {
                        if (other != null) others.add(other);
                    });
        }
        return generated.handle((done, error) -> new Land(spot, others));
    }

    /** The chunks that the server needs before it shows the one with the spot. A teleport does not wait for them. */
    public void loadFirst(Location spot) {
        loadAround(spot, 1, true);
    }

    private static CompletableFuture<Void> loadAround(Location spot, int radius, boolean urgent) {
        List<CompletableFuture<?>> chunks = new ArrayList<>();
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                chunks.add(spot.getWorld().getChunkAtAsync((spot.getBlockX() >> 4) + x, (spot.getBlockZ() >> 4) + z, true, urgent));
            }
        }
        return CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new))
                .orTimeout(SECONDS_TO_SEARCH, TimeUnit.SECONDS).exceptionally(error -> null);
    }

    private final class Search {
        final World world;
        final SearchRules rules;
        final Area area;
        final boolean urgent;
        /** Only for one biome: looks at many more points, away from the server's threads, and believes the generator. */
        final boolean oneBiome;
        final CompletableFuture<Result> result = new CompletableFuture<>();
        final Map<Miss, Integer> misses = new EnumMap<>(Miss.class);
        int chunks = 0;
        /** Where the biome of the point was looked up. In caves it depends on the height. */
        int height;

        Search(World world, SearchRules rules, Area area, boolean urgent, boolean oneBiome) {
            this.world = world;
            this.rules = rules;
            this.area = area;
            this.urgent = urgent;
            this.oneBiome = oneBiome;
        }

        void start() {
            result.orTimeout(SECONDS_TO_SEARCH, TimeUnit.SECONDS);
            next();
        }

        private void next() {
            if (!oneBiome) step();
            else if (plugin.isEnabled()) Bukkit.getAsyncScheduler().runNow(plugin, task -> step());
        }

        private void step() {
            if (result.isDone()) return; // it took too long, or nobody needs it any more
            try {
                look();
            } catch (Throwable problem) { // a world generator of another plugin can throw anything
                result.completeExceptionally(problem);
            }
        }

        private void look() {
            Area.Point point = chunks < MAX_CHUNKS ? pick() : null;
            if (point == null) {
                result.complete(new Result(null, chunks, misses, null));
                return;
            }
            chunks++;
            withChunk(world, point.x() >> 4, point.z() >> 4, urgent, result, () -> {
                Location spot = lookAround(point);
                if (spot != null) result.complete(new Result(spot, chunks, misses, null));
                else next();
            });
        }

        /** A safe spot in this chunk, or null. */
        CompletableFuture<@Nullable Location> lookAt(int chunkX, int chunkZ) {
            CompletableFuture<Location> found = new CompletableFuture<>();
            ThreadLocalRandom random = ThreadLocalRandom.current();
            height = random.nextInt(area.minY(), area.maxY() + 1);
            Area.Point point = new Area.Point((chunkX << 4) + random.nextInt(16), (chunkZ << 4) + random.nextInt(16));
            withChunk(world, chunkX, chunkZ, urgent, found, () -> found.complete(lookAround(point)));
            return found.orTimeout(SECONDS_TO_SEARCH, TimeUnit.SECONDS).exceptionally(error -> null);
        }

        /**
         * A random point worth loading a chunk for. The biome comes from the world generator, which is a guess for worlds
         * that were not made by it, so when it dislikes every point the last one is tried anyway.
         */
        private @Nullable Area.Point pick() {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            Area.Point last = null;
            for (int i = 0; i < (oneBiome ? MAX_BIOME_POINTS : MAX_POINTS); i++) {
                Area.Point point = area.random(random);
                if (!isInsideBorder(point.x(), point.z())) {
                    miss(Miss.BORDER);
                    continue;
                }
                last = point;
                // high up for the surface, because a cave biome can lie below where players land
                height = area.caves() ? random.nextInt(area.minY(), area.maxY() + 1) : world.getMaxHeight() - 1;
                NamespacedKey biome = world.getComputedBiome(point.x(), height, point.z()).getKey();
                if (rules.wants(biome) && (area.caves() || !isMostlyUnsafe(biome) || rules.allowedBiomes().contains(biome))) return point;
                miss(Miss.BIOME);
            }
            return oneBiome ? null : last;
        }

        /** Tries places all over the chunk of this point, and those where a teleport needs no other chunk first. */
        private @Nullable Location lookAround(Area.Point point) {
            int chunkX = point.x() >> 4 << 4;
            int chunkZ = point.z() >> 4 << 4;
            for (int i = 0; i < 2 * 16; i++) {
                int x = chunkX + (point.x() + i / 4 % 4 * STEP & 15);
                int z = chunkZ + (point.z() + i % 4 * STEP & 15);
                boolean first = i < 16;
                if ((isInTheMiddle(x) && isInTheMiddle(z)) != first || !area.contains(x, z)) continue;
                if (!isInsideBorder(x, z)) {
                    miss(Miss.BORDER);
                    continue;
                }
                int y = findHeight(x, z);
                if (y == Integer.MIN_VALUE) continue;
                // the biome that the game shows: getBiome() leaves out how it blurs the borders
                if (!rules.wants(world.getComputedBiome(x, y, z).getKey())) {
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
            // under the open sky is not in a cave; the nether has a roof
            int highest = world.getEnvironment() == World.Environment.NETHER ? area.maxY()
                    : Math.min(area.maxY(), world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) - ROCK_ABOVE);
            // up from the height with the right biome. It is a random one, so players do not all end up on the lowest floor
            int span = highest - area.minY() + 1;
            for (int i = 0; i < span; i++) {
                int y = area.minY() + (height - area.minY() + i) % span;
                if (isSafe(world, x, y, z)) return y;
            }
            miss(Miss.UNSAFE);
            return Integer.MIN_VALUE;
        }

        private static boolean isInTheMiddle(int coordinate) {
            int inChunk = coordinate & 15;
            return inChunk >= TELEPORT_MARGIN && inChunk <= 15 - TELEPORT_MARGIN;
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
