package dev.rtpie.search;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.TestServer;
import dev.rtpie.config.SearchRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpotFinderTest {

    private RTPiePlugin plugin;
    private TestServer.FlatWorld world;

    @BeforeEach
    void setUp() {
        world = TestServer.start().addFlatWorld("world");
        plugin = MockBukkit.load(RTPiePlugin.class);
        world.chunksLoaded = 0;
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static SearchRules rules(int min, int max, Set<NamespacedKey> blocked) {
        SearchRules d = SearchRules.DEFAULT;
        return new SearchRules(d.shape(), SearchRules.Center.POINT, 0, 0, min, max, null, null, d.mode(), Set.of(), blocked);
    }

    private SpotFinder.Result find(SearchRules rules) {
        return plugin.finder().find(world, rules, null, true).join();
    }

    /** This search starts on another thread and ends on the server's, which therefore has to go on. */
    private SpotFinder.Result findDesert() throws InterruptedException {
        CompletableFuture<SpotFinder.Result> search = plugin.finder().findBiome(world, rules(0, 5000, Set.of()), Biome.DESERT.getKey(), null);
        for (int i = 0; i < 1000 && !search.isDone(); i++) {
            Thread.sleep(5);
            MockBukkit.getMock().getScheduler().performOneTick();
        }
        assertTrue(search.isDone());
        return search.join();
    }

    @Test
    void aSpotIsOnTopOfTheGroundInsideTheArea() {
        for (int i = 0; i < 200; i++) {
            SpotFinder.Result result = find(rules(500, 2000, Set.of()));
            Location spot = result.spot();
            assertNotNull(spot);
            assertEquals(TestServer.FlatWorld.GROUND + 1, spot.getBlockY());
            int distance = Math.max(Math.abs(spot.getBlockX()), Math.abs(spot.getBlockZ()));
            assertTrue(distance >= 499 && distance <= 2001, "distance " + distance);
            assertEquals(1, result.chunks());
        }
    }

    @Test
    void oceansAreSkippedWithoutLoadingThem() {
        world.ocean = (x, z) -> x < 1500 ? 1 : 0; // seven eighths of the area is water
        for (int i = 0; i < 100; i++) {
            Location spot = find(rules(0, 2000, Set.of())).spot();
            assertNotNull(spot);
            assertTrue(spot.getBlockX() >= 1500);
        }
        assertTrue(world.chunksLoaded < 130, world.chunksLoaded + " chunks for 100 spots");
    }

    @Test
    void aTeleportToTheSpotNeedsNoOtherChunk() {
        for (int i = 0; i < 100; i++) {
            Location spot = find(rules(0, 2000, Set.of())).spot();
            assertNotNull(spot);
            for (int inChunk : new int[] {spot.getBlockX() & 15, spot.getBlockZ() & 15}) {
                assertTrue(inChunk >= 3 && inChunk <= 12, "block " + inChunk + " of the chunk");
            }
        }
    }

    @Test
    void oneBiomeIsFoundHoweverRareItIs() throws InterruptedException {
        world.desert = (x, z) -> Math.floorMod(x, 1000) < 32 && Math.floorMod(z, 1000) < 32 ? 1 : 0; // one place in a thousand
        for (int i = 0; i < 20; i++) {
            Location spot = findDesert().spot();
            assertNotNull(spot);
            assertEquals(Biome.DESERT, world.getBiome(spot.getBlockX(), spot.getBlockY(), spot.getBlockZ()));
        }
    }

    @Test
    void aBiomeThatIsNotThereCostsNoChunks() throws InterruptedException {
        SpotFinder.Result result = findDesert();
        assertNull(result.spot());
        assertEquals(0, world.chunksLoaded);
    }

    @Test
    void anotherPlaceInTheSameChunkIsTriedFirst() {
        world.generatorSaysOcean = (x, z) -> 0;
        world.ocean = (x, z) -> (z & 15) < 11 ? 1 : 0; // some land in every chunk
        for (int i = 0; i < 100; i++) assertNotNull(find(rules(0, 1999, Set.of())).spot()); // no chunk with only its edge inside
        assertEquals(100, world.chunksLoaded);
    }

    @Test
    void aMapThatTheGeneratorDidNotMakeStillWorks() {
        world.generatorSaysOcean = (x, z) -> 1; // but it is land everywhere
        SpotFinder.Result result = find(rules(0, 2000, Set.of()));
        assertNotNull(result.spot());
        assertEquals(1, result.chunks());
    }

    @Test
    void aBlockedBiomeIsNeverUsed() {
        SpotFinder.Result result = find(rules(0, 2000, Set.of(Biome.PLAINS.getKey())));
        assertNull(result.spot());
        assertEquals(32, result.chunks()); // the generator could be wrong, so it did go and look
        assertTrue(result.misses().get(SpotFinder.Miss.BIOME) > 0);
    }

    @Test
    void aSearchWithoutAnySafePlaceEndsAndSaysWhy() {
        world.ground = Material.MAGMA_BLOCK;
        SpotFinder.Result result = find(rules(0, 2015, Set.of())); // ends where a chunk does
        assertNull(result.spot());
        assertEquals(32, result.chunks());
        assertEquals("512 no safe ground", RTPiePlugin.describe(result));
    }

    @Test
    void aRingOutsideTheBorderFallsBackToTheInside() {
        world.getWorldBorder().setCenter(0, 0);
        world.getWorldBorder().setSize(200);
        SpotFinder.Result result = find(rules(5_000, 10_000, Set.of()));
        // the ring lies outside of the border, so the search falls back to everything inside it
        assertNotNull(result.spot());
        assertTrue(world.getWorldBorder().isInside(result.spot()));
    }

    @Test
    void aBrokenChunkFailsTheSearchInsteadOfHangingIt() {
        world.chunk = CompletableFuture.failedFuture(new IllegalStateException("disk full"));
        assertTrue(plugin.finder().find(world, rules(0, 100, Set.of()), null, true).isCompletedExceptionally());
    }

    @Test
    void aSpotIsLookedAtAgainBeforeItIsUsed() {
        Location spot = find(rules(0, 2000, Set.of())).spot();
        assertNotNull(spot);
        assertTrue(plugin.finder().isStillSafe(spot).join());
        world.ground = Material.LAVA;
        assertFalse(plugin.finder().isStillSafe(spot).join());
    }
}
