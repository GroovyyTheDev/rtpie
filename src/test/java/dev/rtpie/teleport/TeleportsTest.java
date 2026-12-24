package dev.rtpie.teleport;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.TestServer;
import dev.rtpie.api.RTPiePreTeleportEvent;
import dev.rtpie.api.RTPieTeleportEvent;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whole teleports, from the command to the landing. */
class TeleportsTest {

    private TestServer server;
    private TestServer.FlatWorld world;
    private RTPiePlugin plugin;
    private TestServer.TestPlayer player;
    private Location start;

    @BeforeEach
    void setUp() {
        server = TestServer.start();
        world = server.addFlatWorld("world");
        plugin = MockBukkit.load(RTPiePlugin.class);
        player = server.join("Steve");
        start = player.getLocation();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void config(String text) {
        try {
            Files.writeString(plugin.getDataPath().resolve("config.yml"), text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        assertTrue(plugin.reload());
    }

    private void seconds(int seconds) {
        server.getScheduler().performTicks(seconds * 20L);
    }

    private boolean hasMoved() {
        return !player.getLocation().equals(start);
    }

    @Test
    void itWorksWithoutAnySetUp() {
        player.performCommand("rtp");
        assertTrue(player.messages().contains("Teleporting in 3 seconds"));
        seconds(2);
        assertFalse(hasMoved());
        seconds(2);
        assertTrue(hasMoved());
        assertTrue(player.messages().contains("Teleported to"));
        int distance = (int) Math.max(Math.abs(player.getLocation().getX() - world.getSpawnLocation().getX()),
                Math.abs(player.getLocation().getZ() - world.getSpawnLocation().getZ()));
        assertTrue(distance >= 248 && distance <= 5002, "distance " + distance);

        player.performCommand("rtp");
        String answer = player.messages();
        assertTrue(answer.contains("again in 5m") || answer.contains("again in 4m"), answer);
    }

    @Test
    void movingOrGettingHurtEndsTheDelay() {
        player.performCommand("rtp");
        player.teleport(start.clone().add(3, 0, 0));
        seconds(5);
        assertTrue(player.messages().contains("you moved"));

        player.performCommand("rtp");
        player.simulateDamage(1, server.join("Alex"));
        assertTrue(player.messages().contains("you got hurt"));
        Location here = player.getLocation();
        seconds(5);
        assertEquals(here, player.getLocation());
        player.performCommand("rtp"); // and nothing is left over
        assertTrue(player.messages().contains("Teleporting in"));
    }

    @Test
    void aBiomeCanBeChosen() throws InterruptedException {
        config("defaults: { delay: 0, cooldown: 0, blocked-biomes: [plains] }\nready-spots: 0");
        world.desert = (x, z) -> x < 0 ? 1 : 0;

        player.performCommand("rtp desert"); // for operators only, unless they are given the permission
        assertTrue(player.messages().contains("no world called desert"));
        player.performCommand("rtp world desert");
        assertTrue(player.messages().contains("don't have permission"));

        player.addAttachment(plugin, "rtpie.biome", true);
        assertEquals(List.of("desert"), plugin.getCommand("rtp").tabComplete(player, "rtp", new String[] {"d"}));
        for (String command : List.of("rtp desert", "rtp world minecraft:desert", "rtp DESERT")) {
            player.performCommand(command);
            for (int i = 0; i < 100 && !hasMoved(); i++) { // the search is on another thread
                Thread.sleep(10);
                seconds(1);
            }
            assertTrue(hasMoved(), command);
            assertTrue(player.getLocation().getX() < 0);
            player.messages();
            player.teleport(start);
        }
        for (String biome : List.of("deep_ocean", "lush_caves", "plains", "nonsense")) { // unsafe, below ground, blocked, a typo
            player.performCommand("rtp " + biome);
            assertTrue(player.messages().contains("no biome called " + biome), biome);
        }
    }

    @Test
    void thereIsAReadySpotForEveryoneOnline() {
        config("ready-spots: 2");
        seconds(10);
        assertEquals(2, plugin.cache().size(world, plugin.config().rules("world", null).search()));
        for (int i = 0; i < 11; i++) server.join("Player" + i);
        seconds(10);
        assertEquals(12, plugin.cache().size(world, plugin.config().rules("world", null).search()));
    }

    @Test
    void onlyOneTeleportAtATime() {
        player.performCommand("rtp");
        player.performCommand("rtp");
        assertTrue(player.messages().contains("already on your way"));
    }

    @Test
    void aSlowSearchIsWaitedFor() {
        config("defaults: { delay: 1 }\nready-spots: 0");
        world.chunk = new CompletableFuture<>();
        player.performCommand("rtp");
        seconds(3);
        assertTrue(player.messages().contains("Finding a safe place"));
        assertFalse(hasMoved());
        world.chunk.complete(null);
        seconds(1);
        assertTrue(hasMoved());
    }

    @Test
    void leavingDuringASearchEndsIt() {
        config("defaults: { delay: 0 }\nready-spots: 0");
        world.chunk = new CompletableFuture<>();
        player.performCommand("rtp");
        player.disconnect();
        world.chunk.complete(null);
        seconds(1);
        assertEquals(0, plugin.cooldowns().remaining(player.getUniqueId(), 1000));
    }

    @Test
    void noSafePlaceMeansNoCooldown() {
        config("defaults: { delay: 0 }\nready-spots: 0");
        world.ground = Material.LAVA;
        player.performCommand("rtp");
        assertTrue(player.messages().contains("no safe place"));
        world.ground = Material.STONE;
        player.performCommand("rtp");
        assertTrue(hasMoved());
    }

    @Test
    void readySpotsAreUsedAndReplaced() {
        config("defaults: { delay: 0, cooldown: 0 }\nready-spots: 3");
        seconds(20);
        var rules = plugin.config().rules("world", null).search();
        assertEquals(3, plugin.cache().size(world, rules));
        player.performCommand("rtp");
        assertTrue(hasMoved());
        assertEquals(2, plugin.cache().size(world, rules));
        seconds(10);
        assertEquals(3, plugin.cache().size(world, rules));

        world.ground = Material.LAVA; // everything that was ready has gone bad
        player.performCommand("rtp");
        assertTrue(player.messages().contains("no safe place"));
        assertEquals(0, plugin.cache().size(world, rules));
    }

    @Test
    void permissionsAndClosedWorldsAreRespected() {
        server.addFlatWorld("mining");
        server.addFlatWorld("lobby");
        server.addFlatWorld("closed");
        config("defaults: { delay: 0 }\nper-world-permission: true\nworlds: { lobby: { redirect: mining }, closed: { enabled: false } }");

        player.performCommand("rtp nowhere");
        assertTrue(player.messages().contains("no world called nowhere"));
        player.performCommand("rtp mining");
        assertTrue(player.messages().contains("permission to go to mining"));
        player.addAttachment(plugin, "rtpie.world.lobby", true);
        player.performCommand("rtp lobby"); // may enter the lobby, but not where it leads
        assertTrue(player.messages().contains("permission to go to mining"));
        player.addAttachment(plugin, "rtpie.world.closed", true);
        player.performCommand("rtp closed");
        assertTrue(player.messages().contains("no random teleports in closed"));
        assertFalse(hasMoved());

        player.addAttachment(plugin, "rtpie.world.mining", true);
        player.performCommand("rtp lobby");
        assertEquals("mining", player.getWorld().getName());

        player.addAttachment(plugin, "rtpie.use", false);
        player.performCommand("rtp");
        assertTrue(player.messages().contains("don't have permission"));
    }

    @Test
    void anAdminCanSendAnyoneAnywhere() {
        server.addFlatWorld("closed");
        config("worlds: { closed: { enabled: false } }");
        plugin.cooldowns().start(player.getUniqueId());
        server.dispatchCommand(server.getConsoleSender(), "rtpie send Steve closed");
        seconds(1);
        assertEquals("closed", player.getWorld().getName());

        player.performCommand("rtpie reload");
        assertFalse(player.messages().contains("Reloaded"));
    }

    @Test
    void otherPluginsCanStopOrRedirectATeleport() {
        config("defaults: { delay: 0, cooldown: 0 }");
        Location elsewhere = new Location(world, 12, 80, 34);
        int[] arrivals = {0};
        boolean[] stop = {true};
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            void before(RTPiePreTeleportEvent event) {
                event.setCancelled(stop[0]);
                event.setDestination(elsewhere);
            }

            @EventHandler
            void after(RTPieTeleportEvent event) {
                arrivals[0]++;
                assertEquals(elsewhere, event.getTo());
            }
        }, plugin);
        player.performCommand("rtp");
        assertFalse(hasMoved());
        stop[0] = false;
        player.performCommand("rtp");
        assertEquals(elsewhere.getBlockX(), player.getLocation().getBlockX());
        assertEquals(1, arrivals[0]);
    }

    @Test
    void aTeleportIsPaidForAndAFailedOneIsRefunded() {
        double[] balance = {15};
        Plugin vault = MockBukkit.createMockPlugin("Vault");
        Economy economy = (Economy) Proxy.newProxyInstance(Economy.class.getClassLoader(), new Class<?>[]{Economy.class}, (self, method, args) ->
                switch (method.getName()) {
                    case "has" -> balance[0] >= (double) args[1];
                    case "withdrawPlayer" -> {
                        balance[0] -= (double) args[1];
                        yield new EconomyResponse(0, 0, EconomyResponse.ResponseType.SUCCESS, "");
                    }
                    case "depositPlayer" -> {
                        balance[0] += (double) args[1];
                        yield new EconomyResponse(0, 0, EconomyResponse.ResponseType.SUCCESS, "");
                    }
                    case "format" -> "$" + args[0];
                    default -> null;
                });
        server.getServicesManager().register(Economy.class, economy, vault, ServicePriority.Normal);
        config("defaults: { delay: 0, cooldown: 0, cost: 10 }");

        player.canTeleport = false;
        player.performCommand("rtp");
        seconds(1);
        assertEquals(15, balance[0]);
        assertTrue(player.messages().contains("no safe place"));

        player.canTeleport = true;
        player.performCommand("rtp");
        assertEquals(5, balance[0]);
        assertTrue(player.messages().contains("You paid $10.0"));

        Location here = player.getLocation();
        player.performCommand("rtp");
        assertTrue(player.messages().contains("You need $10.0"));
        assertEquals(here, player.getLocation());
    }

    @Test
    void aFreeFallEndsWithoutDamageButOnlyOnce() {
        config("defaults: { delay: 0, free-fall: 50 }\nlanding-protection: 0");
        player.performCommand("rtp");
        assertEquals(TestServer.FlatWorld.GROUND + 51, player.getLocation().getBlockY());
        assertFalse(plugin.teleports().isLandingDamage(player, DamageCause.ENTITY_ATTACK));
        assertTrue(plugin.teleports().isLandingDamage(player, DamageCause.FALL));
        assertFalse(plugin.teleports().isLandingDamage(player, DamageCause.FALL));
    }

    @Test
    void landingProtectionIsNoWayOutOfAFight() {
        config("defaults: { delay: 0 }\nlanding-protection: 5");
        player.performCommand("rtp");
        assertTrue(plugin.teleports().isLandingDamage(player, DamageCause.SUFFOCATION));
        assertFalse(plugin.teleports().isLandingDamage(player, DamageCause.ENTITY_ATTACK));
        assertFalse(plugin.teleports().isLandingDamage(player, DamageCause.LAVA));
    }

    @Test
    void newPlayersCanBeSentSomewhereRandom() {
        config("first-join: { enabled: true, world: world }");
        TestServer.TestPlayer alex = server.join("Alex");
        Location spawn = alex.getLocation();
        seconds(2);
        assertNotEquals(spawn, alex.getLocation());
    }

    @Test
    void aBrokenFileChangesNothingOnReload() throws IOException {
        config("defaults: { cooldown: 77 }");
        Files.writeString(plugin.getDataPath().resolve("config.yml"), "defaults: { cooldown: [");
        assertFalse(plugin.reload());
        assertEquals(77, plugin.config().rules("world", null).cooldown());

        config("defaults: { cooldown: 78 }");
        Files.writeString(plugin.getDataPath().resolve("messages.yml"), "failed: \"\"\nprefix: \"\"\n");
        assertTrue(plugin.reload());
        assertFalse(plugin.messages().has("failed")); // turned off
        assertTrue(plugin.messages().has("cooldown")); // not in the file, so from the bundled one
    }
}
