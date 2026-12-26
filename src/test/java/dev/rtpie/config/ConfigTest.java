package dev.rtpie.config;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.world.WorldMock;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigTest {

    private ServerMock server;
    private final List<String> problems = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Config config(String text) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(text);
        return new Config(yaml, problems);
    }

    @Test
    void theShippedFileHasNoMistakesAndMatchesTheBuiltInValues() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(new File("src/main/resources/config.yml"));
        Config shipped = new Config(yaml, problems);
        Config builtIn = Config.builtIn();

        assertEquals(List.of(), problems);
        assertEquals(Rules.DEFAULT, shipped.rules("world", null));
        assertEquals(builtIn.readySpots, shipped.readySpots);
        assertEquals(builtIn.landingProtection, shipped.landingProtection);
        assertEquals(builtIn.avoidClaims, shipped.avoidClaims);
        assertEquals(builtIn.cancelOnMove, shipped.cancelOnMove);
        assertEquals(builtIn.firstJoin, shipped.firstJoin);
        assertEquals(builtIn.respawnRespectsBed, shipped.respawnRespectsBed);
        assertFalse(shipped.isEnabled(world("world_the_end", World.Environment.THE_END)));
    }

    @Test
    void aGroupWinsOverAWorldAndAWorldOverTheDefaults() throws Exception {
        Config config = config("""
                defaults: { cooldown: 60, delay: 5, radius: { min: 100, max: 3000 } }
                worlds: { mining: { delay: 2, radius: { max: 500 } } }
                groups: { vip: { cooldown: 5 }, slow: { cooldown: 999 } }
                """);
        PlayerMock player = server.addPlayer();
        Rules normal = config.rules("mining", player);
        assertEquals(60, normal.cooldown());
        assertEquals(2, normal.delay());
        assertEquals(500, normal.search().maxRadius());
        assertEquals(100, normal.search().minRadius());

        player.addAttachment(MockBukkit.createMockPlugin(), "rtpie.group.slow", true);
        assertEquals(999, config.rules("mining", player).cooldown());
        player.addAttachment(MockBukkit.createMockPlugin("Second"), "rtpie.group.vip", true);
        Rules vip = config.rules("mining", player);
        assertEquals(5, vip.cooldown()); // the first group in the file
        assertEquals(2, vip.delay());
        assertEquals(normal.search(), vip.search()); // so they share ready spots
        assertEquals(List.of(), problems);
    }

    @Test
    void rulesAreWorkedOutOnce() throws Exception {
        Config config = config("defaults: { cooldown: 60 }");
        assertSame(config.rules("world", null), config.rules("world", null));
    }

    @Test
    void numbersCanBeDecimalsOrQuoted() throws Exception {
        Config config = config("defaults: { cooldown: 50.0, delay: '7', cost: 1.5 }");
        assertEquals(50, config.rules("world", null).cooldown());
        assertEquals(7, config.rules("world", null).delay());
        assertEquals(1.5, config.rules("world", null).cost());
        assertEquals(List.of(), problems);
    }

    @Test
    void everyMistakeIsNamedAndTheRestStillWorks() throws Exception {
        Config config = config("""
                defaults:
                  shape: triangle
                  cooldown: soon
                  delay: -4
                  raduis: 100
                  blocked-biomes: [desert, plians]
                worlds:
                  world: { radius: { min: 900, max: 200 } }
                unsafe-blocks: [GOLD_BLOCK, NOT_A_BLOCK]
                avoid-claims: maybe
                """);
        String all = String.join("\n", problems);
        for (String part : List.of("defaults.shape: 'triangle'", "defaults.cooldown: 'soon'", "defaults.delay: -4", "defaults.raduis",
                "'plians'", "worlds.world.radius: min (900)", "'NOT_A_BLOCK'", "avoid-claims: 'maybe'")) {
            assertTrue(all.contains(part), part + " is not in:\n" + all);
        }
        assertEquals(8, problems.size(), all);

        Rules rules = config.rules("world", null);
        assertEquals(SearchRules.Shape.SQUARE, rules.search().shape());
        assertEquals(Rules.DEFAULT.cooldown(), rules.cooldown());
        assertEquals(0, rules.delay());
        assertEquals(0, rules.search().minRadius());
        assertEquals(200, rules.search().maxRadius());
        assertEquals(Set.of(NamespacedKey.minecraft("desert")), rules.search().blockedBiomes());
        assertEquals(Set.of(Material.GOLD_BLOCK), config.unsafeBlocks);
        assertTrue(config.avoidClaims);
    }

    @Test
    void aWorldCanChangeTheCentreWhicheverWayItIsWritten() throws Exception {
        Config config = config("""
                defaults: { center: { x: 5, z: 6 } }
                worlds: { a: { center: player }, b: { cooldown: 1 } }
                """);
        assertTrue(config.rules("a", null).search().followsPlayer());
        assertEquals(SearchRules.Center.POINT, config.rules("b", null).search().center());
        assertEquals(5, config.rules("b", null).search().centerX());
    }

    @Test
    void redirectsFollowChainsAndCirclesEnd() throws Exception {
        Config config = config("""
                worlds: { lobby: { redirect: hub }, hub: { redirect: world }, a: { redirect: b }, b: { redirect: a }, closed: { enabled: false } }
                """);
        assertEquals("world", config.destination("lobby"));
        assertEquals("world", config.destination("LOBBY"));
        assertTrue(Set.of("a", "b").contains(config.destination("a")));
        assertEquals("unlisted", config.destination("unlisted"));
        assertFalse(config.isEnabled(world("closed", World.Environment.NORMAL)));
        assertTrue(config.isEnabled(world("unlisted", World.Environment.NORMAL)));
    }

    private static World world(String name, World.Environment environment) {
        WorldMock world = new WorldMock();
        world.setName(name);
        world.setEnvironment(environment);
        return world;
    }

    @Test
    void anEndIsOffUntilItIsListedWhateverItsName() throws Exception {
        World end = world("survival_the_end", World.Environment.THE_END);
        assertFalse(config("").isEnabled(end));
        assertTrue(config("worlds: { survival_the_end: { enabled: true } }").isEnabled(end));
    }

    @Test
    void mistakesOneLevelDownAreNamedToo() throws Exception {
        for (String text : List.of("defaults: { radius: { maxx: 3000 } }", "defaults: { radius: 1000 }", "defaults: { y: 80 }",
                "defaults: { y: { min: 200, max: 100 } }", "defaults: { center: { x: 0, y: 0 } }", "cancel-delay-on: { moves: false }",
                "respawn: { enable: true }", "worlds: [ world ]", "worlds: { world_nether: false }", "defaults: { allowed-biomes: [plain] }")) {
            problems.clear();
            config(text);
            assertFalse(problems.isEmpty(), text);
        }
    }

    @Test
    void aSingleValueIsAListOfOne() throws Exception {
        Config config = config("defaults: { allowed-biomes: desert, commands: say hi }\nunsafe-blocks: stone");
        assertEquals(Set.of(NamespacedKey.minecraft("desert")), config.rules("world", null).search().allowedBiomes());
        assertEquals(List.of("say hi"), config.rules("world", null).commands());
        assertEquals(Set.of(Material.STONE), config.unsafeBlocks);
        assertEquals(List.of(), problems);
    }

    @Test
    void theLongestCooldownIncludesWorldsAndGroups() throws Exception {
        assertEquals(900, config("defaults: { cooldown: 60 }\nworlds: { a: { cooldown: 500 } }\ngroups: { g: { cooldown: \"900\" } }").longestCooldown());
    }
}
