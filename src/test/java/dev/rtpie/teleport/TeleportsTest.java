package dev.rtpie.teleport;

import com.google.common.base.Function;
import dev.rtpie.RTPiePlugin;
import dev.rtpie.TestServer;
import dev.rtpie.config.WorldSwitches;
import dev.rtpie.api.RTPiePreTeleportEvent;
import dev.rtpie.api.RTPieTeleportEvent;
import dev.rtpie.search.SpotCache;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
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
    void theDefaultsTeleportAPlayer() {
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
    void everyWorldHasItsOwnCooldownIfTheOwnerWantsThat() {
        server.addFlatWorld("mining");
        config("defaults: { delay: 0 }\ncooldown-per-world: true");
        player.performCommand("rtp");
        player.messages();
        player.performCommand("rtp world");
        assertTrue(player.messages().contains("again in"));
        player.performCommand("rtp mining");
        assertEquals("mining", player.getWorld().getName());

        config("defaults: { delay: 0 }\ncooldown-per-world: false"); // the last one counts everywhere, from the next moment
        server.addFlatWorld("third");
        player.messages();
        player.performCommand("rtp third");
        assertTrue(player.messages().contains("again in"));
    }

    private void admin(String command) {
        assertTrue(server.dispatchCommand(server.getConsoleSender(), command));
    }

    @Test
    void nobodyGetsIntoAWorldThatIsOff() {
        config("defaults: { delay: 0, cooldown: 0 }\nworlds: { lobby: { redirect: mining } }\ngroups: { vip: { delay: 0 } }");
        server.addFlatWorld("mining");
        server.addFlatWorld("lobby");
        player.setOp(true);
        admin("rtpie disable mining");
        for (String command : List.of("rtp mining", "rtp mining plains", "rtp lobby", "rtpie send Steve mining", "rtpie send Steve lobby")) {
            player.messages();
            player.performCommand(command);
            seconds(1);
            assertFalse(hasMoved(), command);
            assertTrue(player.messages().contains("are turned off"), command);
        }
        admin("rtpie send Steve mining");
        seconds(1);
        assertFalse(hasMoved());
        assertFalse(plugin.getCommand("rtp").tabComplete(player, "rtp", new String[] {"m"}).contains("mining"));

        player.teleport(new Location(server.getWorld("mining"), 0, 65, 0)); // being there already does not help
        player.messages();
        player.performCommand("rtp");
        player.performCommand("rtpie send Steve");
        seconds(1);
        assertEquals(0, player.getLocation().getX());

        admin("rtpie enable mining");
        player.performCommand("rtp");
        seconds(1);
        assertTrue(player.getLocation().getX() != 0);
    }

    @Test
    void turningAWorldOffStopsThoseWhoAreWaiting() {
        config("defaults: { delay: 3 }");
        player.performCommand("rtp");
        seconds(2);
        admin("rtpie disable world");
        seconds(3);
        assertFalse(hasMoved());
        assertTrue(player.messages().contains("are turned off"));
        admin("rtpie enable world");
        player.performCommand("rtp"); // it did not start the cooldown
        seconds(4);
        assertTrue(hasMoved());
    }

    @Test
    void aWorldStaysOffUntilTheFileSaysSomethingNew() {
        config("defaults: { delay: 0, cooldown: 0 }");
        admin("rtpie disable world");
        assertTrue(plugin.reload());
        assertFalse(plugin.isOn(world));
        WorldSwitches afterRestart = new WorldSwitches(plugin.getDataPath().resolve("worlds.txt"), plugin.getLogger());
        assertTrue(afterRestart.load());
        assertFalse(afterRestart.isOn(world, plugin.config()));

        config("worlds: { world: { enabled: false } }"); // the owner writes it down
        assertFalse(plugin.isOn(world));
        config("worlds: { world: { enabled: true } }"); // and changes their mind, which is newer than the command
        assertTrue(plugin.isOn(world));
        assertTrue(plugin.reload());
        assertTrue(plugin.isOn(world));
    }

    @Test
    void theServerSpreadsPlayersOnlyInTheWorldTheyAreIn() {
        server.addFlatWorld("mining");
        config("worlds: { world: { enabled: false }, mining: { enabled: false } }");
        plugin.teleports().request(player, "mining", null, Teleports.Cause.SERVER);
        seconds(1);
        assertFalse(hasMoved());
        plugin.teleports().request(player, "world", null, Teleports.Cause.SERVER);
        seconds(1);
        assertTrue(hasMoved());
    }

    @Test
    void oneWorldCanNeedAPermission() {
        server.addFlatWorld("mining");
        config("defaults: { delay: 0, cooldown: 0 }\nworlds: { mining: { permission: true } }");
        player.performCommand("rtp mining");
        assertTrue(player.messages().contains("don't have permission to go to mining"));
        player.teleport(new Location(server.getWorld("mining"), 0, 65, 0));
        player.performCommand("rtp"); // also there
        assertEquals(0, player.getLocation().getX());
        player.performCommand("rtp world"); // the others need none
        assertEquals("world", player.getWorld().getName());
        player.addAttachment(plugin, "rtpie.world.mining", true);
        player.performCommand("rtp mining");
        assertEquals("mining", player.getWorld().getName());
    }

    @Test
    void onePermissionForOneBiome() throws InterruptedException {
        config("defaults: { delay: 0, cooldown: 0 }\nready-spots: 0");
        world.desert = (x, z) -> x < 0 ? 1 : 0;
        player.addAttachment(plugin, "rtpie.biome.desert", true);
        assertEquals(List.of("desert"), plugin.getCommand("rtp").tabComplete(player, "rtp", new String[] {"d"}));
        assertEquals(List.of(), plugin.getCommand("rtp").tabComplete(player, "rtp", new String[] {"p"}));
        player.performCommand("rtp world plains");
        assertTrue(player.messages().contains("don't have permission"));
        player.performCommand("rtp desert");
        for (int i = 0; i < 100 && !hasMoved(); i++) {
            Thread.sleep(10);
            seconds(1);
        }
        assertTrue(player.getLocation().getX() < 0 && hasMoved());
    }

    @Test
    void aReloadSaysInTheChatWhatIsWrong() throws IOException {
        player.setOp(true);
        Files.writeString(plugin.getDataPath().resolve("config.yml"), "defaults: { cooldwon: 5, cost: 10 }\nready-spots: many");
        player.performCommand("rtpie reload");
        String answer = player.messages();
        assertTrue(answer.contains("Mistakes in the files: 3"), answer);
        assertTrue(answer.contains("- config.yml: defaults.cooldwon: there is no such setting"), answer);
        assertTrue(answer.contains("- config.yml: ready-spots: 'many' is not a number, using 5"), answer);
        assertTrue(answer.contains("there is no Vault with an economy"), answer);

        Files.writeString(plugin.getDataPath().resolve("config.yml"), "ready-spots: 5\ndefaults: { cooldown: [");
        player.performCommand("rtpie reload");
        answer = player.messages();
        assertTrue(answer.contains("Nothing was reloaded") && answer.contains("- config.yml cannot be read: line "), answer);

        Files.writeString(plugin.getDataPath().resolve("config.yml"), "worlds: { a: 1, b: 1, c: 1, d: 1, e: 1, f: 1 }");
        player.performCommand("rtpie reload");
        answer = player.messages();
        assertTrue(answer.contains("and 4 more") && answer.lines().filter(line -> line.startsWith("- ")).count() == 8, answer); // each does nothing, and is not there

        Files.writeString(plugin.getDataPath().resolve("config.yml"), "ready-spots: 5");
        player.performCommand("rtpie reload");
        assertEquals("RTPie » Reloaded.\n", player.messages());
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
        assertEquals(0, plugin.cooldowns().remaining(player.getUniqueId(), null, 1000));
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

    private int ready() {
        return plugin.cache().size(world, plugin.config().rules("world", null).search());
    }

    @Test
    void aCancelledTeleportGivesItsSpotBack() {
        seconds(20);
        assertEquals(5, ready());
        int before = world.chunksLoaded;
        for (int i = 0; i < 60; i++) {
            player.performCommand("rtp");
            assertTrue(player.messages().contains("Teleporting in"));
            player.teleport(start.clone().add(i % 2 == 0 ? 2 : 0, 0, 0));
            seconds(1);
            assertTrue(player.messages().contains("you moved"));
        }
        // a ready spot is looked at again, which loads the 3 x 3 chunks around it. One spot was found while the first was out,
        // with 7 x 7 chunks, of which eight are looked at for more spots
        assertTrue(world.chunksLoaded - before <= 60 * 10 + 1 + 49 + 8, "chunks " + (world.chunksLoaded - before));
        player.performCommand("rtp");
        player.disconnect();
        assertTrue(ready() >= 5);
    }

    @Test
    void aSearchThatNobodyElseCanUseIsFollowedByAPause() {
        config("defaults: { center: player }");
        player.performCommand("rtp");
        player.messages();
        player.simulateDamage(1, server.join("Alex"));
        player.messages();
        player.performCommand("rtp");
        String answer = player.messages();
        assertTrue(answer.contains("again in 10s") || answer.contains("again in 9s"), answer);
    }

    @Test
    void aReloadAndARestartKeepTheSpots() {
        seconds(20);
        config("defaults: { cooldown: 10 }");
        assertEquals(5, ready());
        plugin.cache().save();
        plugin.cache().stop();
        SpotCache next = new SpotCache(plugin, plugin.finder(), plugin.getDataPath().resolve("spots.txt"));
        next.load();
        next.restart(); // as when the plugin starts
        next.stop();
        next.restart();
        assertEquals(5, next.size(world, plugin.config().rules("world", null).search()));
        assertFalse(Files.exists(plugin.getDataPath().resolve("spots.txt")));

        config("defaults: { radius: { max: 900 } }"); // another area needs other spots
        assertEquals(0, ready());
    }

    @Test
    void theLandAroundReadySpotsIsGenerated() {
        config("ready-spots: 2");
        world.chunksLoaded = 0;
        seconds(20);
        assertEquals(2, ready());
        assertTrue(world.chunksLoaded >= 2 * 49, world.chunksLoaded + " chunks");
        int all = world.chunksLoaded;
        seconds(20);
        assertEquals(all, world.chunksLoaded); // once for each spot
    }

    @Test
    void aGeneratorThatThrowsStopsNothing() {
        config("defaults: { delay: 0 }\nready-spots: 1");
        world.generatorSaysOcean = (x, z) -> {
            throw new IllegalStateException("on purpose");
        };
        seconds(10);
        player.performCommand("rtp");
        assertTrue(player.messages().contains("no safe place"));
        world.generatorSaysOcean = (x, z) -> 0;
        player.performCommand("rtp");
        assertTrue(hasMoved());
        seconds(200);
        assertEquals(1, ready());
    }

    @Test
    void onlyAFewSearchesRunAtOnceAndLeavingEndsOne() {
        config("defaults: { delay: 0, center: player }");
        CompletableFuture<Chunk> chunk = world.chunk = new CompletableFuture<>();
        world.chunksLoaded = 0;
        List<TestServer.TestPlayer> players = new ArrayList<>();
        for (int i = 0; i < 50; i++) players.add(server.join("Player" + i));
        players.forEach(one -> one.performCommand("rtp"));
        int running = world.chunksLoaded;
        assertTrue(running < 50, "running " + running);
        players.getFirst().disconnect();
        assertEquals(running + 1, world.chunksLoaded); // the next one had its turn
        world.chunk = CompletableFuture.completedFuture(null);
        chunk.complete(null);
        server.getScheduler().performTicks(2);
        long landed = players.stream().filter(one -> one.getLocation().getX() != start.getX()).count();
        assertTrue(landed > 0 && landed < 10, "landed " + landed); // they take turns, so no tick gets long
        seconds(2);
        for (TestServer.TestPlayer one : players.subList(1, 50)) assertTrue(one.messages().contains("Teleported to"));
    }

    @Test
    @SuppressWarnings({"deprecation", "removal"})
    void extraHeartsDoNotHideAHit() {
        player.performCommand("rtp");
        TestServer.TestPlayer alex = server.join("Alex");
        hit(alex, DamageModifier.RESISTANCE).callEvent();
        assertFalse(player.messages().contains("you got hurt")); // nothing of it is left
        hit(alex, DamageModifier.ABSORPTION).callEvent();
        assertTrue(player.messages().contains("you got hurt"));
    }

    /** One that would take 7, if something did not take all of it. */
    @SuppressWarnings({"deprecation", "removal"})
    private EntityDamageByEntityEvent hit(TestServer.TestPlayer by, DamageModifier taken) {
        Map<DamageModifier, Double> parts = new EnumMap<>(Map.of(DamageModifier.BASE, 7.0, taken, -7.0));
        Map<DamageModifier, Function<? super Double, Double>> functions = new EnumMap<>(Map.of(DamageModifier.BASE, x -> -0.0,
                taken, x -> -7.0));
        EntityDamageByEntityEvent hit = new EntityDamageByEntityEvent(by, player, DamageCause.ENTITY_ATTACK, DamageSource.builder(
                DamageType.PLAYER_ATTACK).withDirectEntity(by).withCausingEntity(by).build(), parts, functions, false);
        assertEquals(0, hit.getFinalDamage());
        return hit;
    }

    @Test
    void aHitCountsWhileThePlaceIsStillSearchedFor() {
        config("defaults: { delay: 1 }\nready-spots: 0");
        world.chunk = new CompletableFuture<>();
        player.performCommand("rtp");
        seconds(3);
        player.simulateDamage(1, server.join("Alex"));
        world.chunk.complete(null);
        seconds(1);
        assertFalse(hasMoved());
    }

    @Test
    void anAdminGoesBeforeATeleportInItsDelay() {
        server.addFlatWorld("arena");
        player.performCommand("rtp");
        server.dispatchCommand(server.getConsoleSender(), "rtpie send Steve arena");
        seconds(1);
        assertEquals("arena", player.getWorld().getName());
    }

    @Test
    void cavesAreBelowTheGround() {
        config("defaults: { delay: 0 }\nready-spots: 0\nworlds: { world: { search: cave } }");
        player.performCommand("rtp");
        assertTrue(player.messages().contains("no safe place")); // a flat world of solid ground has none
        TestServer.FlatWorld nether = server.addFlatWorld("nether");
        nether.setEnvironment(World.Environment.NETHER);
        config("worlds: { nether: { y: { max: 30 } } }");
        String area = plugin.finder().describeArea(nether, plugin.config().rules("nether", null).search(), null);
        assertTrue(area.endsWith("to 30"), area);
    }

    @Test
    void aFileThatIsNotUtf8StopsNothing() throws IOException {
        Files.write(plugin.getDataPath().resolve("config.yml"), "ready-spots: 2 # f\u00fcr alle\n".getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(plugin.reload());
        assertEquals(2, plugin.config().readySpots);
    }

    @Test
    void sectionSignsAreColoursToo() throws IOException {
        Files.writeString(plugin.getDataPath().resolve("messages.yml"), "prefix: \"§7[§#ff0000RTP] §\"\n");
        assertTrue(plugin.reload());
        player.performCommand("rtp");
        assertTrue(player.messages().contains("[RTP] Teleporting in"));
    }

    @Test
    void aWorldCanHaveADotInItsName() {
        server.addFlatWorld("survival1.21");
        config("worlds: { survival1.21: { cooldown: 5, radius: { max: 700 } } }");
        assertEquals(5, plugin.config().rules("survival1.21", null).cooldown());
        assertEquals(700, plugin.config().rules("survival1.21", null).search().maxRadius());
        assertEquals(List.of(), plugin.problems());
    }

    @Test
    void aSectionThatIsThereTwiceIsNamed() {
        config("worlds: { world: { cooldown: 5 } }\nready-spots: 1\nworlds: { world: { delay: 1 } }");
        assertTrue(plugin.problems().toString().contains("worlds: is in the file more than once"));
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

    /** Where these players land if they teleport at the same moment, with one ready spot. */
    private List<Location> landTogether(int players) {
        seconds(10);
        assertEquals(1, ready());
        List<TestServer.TestPlayer> friends = new ArrayList<>();
        for (int i = 0; i < players; i++) {
            friends.add(server.join("Friend" + i));
            friends.getLast().performCommand("rtp");
        }
        seconds(1);
        return friends.stream().map(TestServer.TestPlayer::getLocation).toList();
    }

    private static List<Double> distancesToFirst(List<Location> landed) {
        return landed.stream().skip(1).map(one -> Math.max(Math.abs(one.getX() - landed.getFirst().getX()), Math.abs(one.getZ() - landed.getFirst().getZ()))).toList();
    }

    @Test
    void aGroupSharesTheLandWhenNoSpotIsLeft() {
        config("defaults: { delay: 0, radius: { min: 2000 } }\nready-spots: 1");
        List<Location> landed = landTogether(10);
        List<Double> apart = distancesToFirst(landed);
        for (Double one : apart.subList(0, 8)) assertTrue(one > 16 && one < 48, "apart " + one);
        assertEquals(9, landed.stream().limit(9).distinct().count());
        for (int i = 1; i <= 4; i++) { // the first ones are in the corners
            assertTrue(Math.abs(landed.get(i).getX() - landed.getFirst().getX()) > 16 && Math.abs(landed.get(i).getZ() - landed.getFirst().getZ()) > 16);
        }
        assertTrue(apart.getLast() > 48, landed.toString()); // there are only nine on that land
    }

    @Test
    void theLandIsOnlySharedIfTheOwnerWantsThat() {
        config("defaults: { delay: 0, radius: { min: 2000 } }\nready-spots: 1\nshare-land: false");
        for (Double apart : distancesToFirst(landTogether(5))) assertTrue(apart > 48, "apart " + apart);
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
        assertTrue(player.messages().contains("Random teleports in closed are turned off"));
        assertFalse(hasMoved());

        player.addAttachment(plugin, "rtpie.world.mining", true);
        player.performCommand("rtp lobby");
        assertEquals("mining", player.getWorld().getName());

        player.addAttachment(plugin, "rtpie.use", false);
        player.performCommand("rtp");
        assertTrue(player.messages().contains("don't have permission"));
    }

    @Test
    void anAdminCanSendSomeoneWithoutPermission() {
        server.addFlatWorld("mining");
        config("worlds: { mining: { permission: true } }");
        plugin.cooldowns().start(player.getUniqueId(), "mining");
        server.dispatchCommand(server.getConsoleSender(), "rtpie send Steve mining");
        seconds(1);
        assertEquals("mining", player.getWorld().getName());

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
