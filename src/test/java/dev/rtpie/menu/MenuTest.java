package dev.rtpie.menu;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.TestServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.io.File;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuTest {

    private TestServer server;
    private TestServer.FlatWorld world;
    private RTPiePlugin plugin;
    private TestServer.TestPlayer player;

    @BeforeEach
    void setUp() {
        server = TestServer.start();
        world = server.addFlatWorld("world");
        server.addFlatWorld("world_nether").setEnvironment(World.Environment.NETHER);
        server.addFlatWorld("old_mine");
        plugin = MockBukkit.load(RTPiePlugin.class);
        player = server.join("Steve");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void write(String file, String text) {
        try {
            Files.writeString(plugin.getDataPath().resolve(file), text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        assertTrue(plugin.reload());
    }

    private Inventory open(String command) {
        player.performCommand(command);
        assertTrue(Menu.isOpen(player));
        return player.getOpenInventory().getTopInventory();
    }

    private void click(int slot) {
        assertInstanceOf(Menu.class, player.getOpenInventory().getTopInventory().getHolder()).click(slot, ClickType.LEFT);
        server.getScheduler().performTicks(2);
    }

    private static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }

    private static String name(ItemStack item) {
        return plain(Objects.requireNonNull(Objects.requireNonNull(item).getItemMeta().displayName()));
    }

    @Test
    void theShippedMenusHaveNoMistakes() {
        assertEquals(List.of(), plugin.problems().stream().filter(problem -> problem.startsWith("menus")).toList());
    }

    @Test
    void aClickTeleports() {
        write("config.yml", "defaults: { delay: 0 }\ncooldown-per-world: true");
        Location start = player.getLocation();
        Inventory items = open("rtp menu");
        assertEquals("Overworld", name(items.getItem(10)));
        assertEquals("Nether", name(items.getItem(11)));
        assertEquals("Old Mine", name(items.getItem(12)));
        assertNull(items.getItem(13));
        assertNull(items.getItem(22)); // the biomes are only for those who can use them
        assertEquals(Material.NETHERRACK, items.getItem(11).getType());
        click(10);
        assertFalse(Menu.isOpen(player));
        assertNotEquals(start, player.getLocation());

        items = open("rtp menu");
        assertTrue(plain(items.getItem(10).lore().getFirst()).startsWith("Again in 4m") || plain(items.getItem(10).lore().getFirst()).startsWith("Again in 5m"));
        assertEquals("Click to teleport", plain(items.getItem(12).lore().getFirst()));
        Location here = player.getLocation();
        click(10);
        assertEquals(here, player.getLocation());
        click(12);
        assertEquals("old_mine", player.getWorld().getName());
    }

    @Test
    void itIsLockedWithoutThePermissionAndFollowsIt() {
        write("config.yml", "defaults: { delay: 0 }\nper-world-permission: true");
        player.addAttachment(plugin, "rtpie.world.world", true);
        Inventory items = open("rtp menu");
        assertEquals(Material.GRASS_BLOCK, items.getItem(10).getType());
        assertEquals(Material.GRAY_DYE, items.getItem(11).getType());
        click(11);
        assertEquals("world", player.getWorld().getName());
        player.addAttachment(plugin, "rtpie.world.world_nether", true); // bought while the menu is open
        server.getScheduler().performTicks(25);
        assertEquals(Material.NETHERRACK, items.getItem(11).getType());
        click(12);
        assertEquals("world", player.getWorld().getName());
    }

    @Test
    void worldsWithoutTeleportsAreNotThere() {
        write("config.yml", "worlds: { old_mine: { enabled: false }, world_nether: { redirect: world } }");
        Inventory items = open("rtp menu");
        assertEquals("Overworld", name(items.getItem(10)));
        assertNull(items.getItem(11));
    }

    @Test
    void aWorldThatIsTurnedOffIsClosed() {
        write("config.yml", "defaults: { delay: 0, cooldown: 0 }");
        player.setOp(true);
        Inventory items = open("rtp menu");
        server.dispatchCommand(server.getConsoleSender(), "rtpie disable old_mine"); // while they look at it
        click(12);
        assertEquals("world", player.getWorld().getName());
        assertTrue(player.messages().contains("are turned off"));
        items = open("rtp menu");
        assertEquals(Material.BARRIER, items.getItem(12).getType());
        click(12);
        assertEquals("world", player.getWorld().getName());
        player.closeInventory();

        write("menus/rtp.yml", "size: 9\nplaces: { unlocked: { click_commands: '[rtp]' }, closed: { material: barrier } }\nitems: { mine: { world: old_mine, slot: 0 } }");
        write("config.yml", "worlds: { old_mine: { enabled: false } }"); // off in the file, but with an item of its own
        items = open("rtp menu");
        assertEquals(Material.BARRIER, items.getItem(0).getType());
        click(0); // the click of unlocked, which tells them
        assertEquals("world", player.getWorld().getName());
        assertTrue(player.messages().contains("are turned off"));
    }

    @Test
    void adminsClickWorldsOnAndOff() {
        server.addFlatWorld("lobby");
        write("config.yml", "worlds: { lobby: { redirect: world }, old_mine: { enabled: false } }");
        player.performCommand("rtpie worlds");
        assertFalse(Menu.isOpen(player));
        player.setOp(true);
        Inventory items = open("rtpie worlds");
        assertEquals("world", name(items.getItem(10)));
        assertEquals("old_mine", name(items.getItem(12)));
        assertEquals("lobby", name(items.getItem(13)));
        assertEquals(Material.BARRIER, items.getItem(12).getType());
        click(12);
        assertTrue(plugin.isOn(server.getWorld("old_mine")));
        assertEquals(Material.GRASS_BLOCK, items.getItem(12).getType());
        click(10);
        assertFalse(plugin.isOn(world));
        assertTrue(player.messages().contains("Random teleports in world are off"));

        player.setOp(false); // who still has the menu open
        click(10);
        assertFalse(plugin.isOn(world));
        assertTrue(player.messages().contains("don't have permission"));
    }

    @Test
    void biomesCanBeChosenOneByOne() throws InterruptedException {
        write("config.yml", "defaults: { delay: 0 }\nready-spots: 0");
        world.desert = (x, z) -> x < 0 ? 1 : 0;
        player.addAttachment(plugin, "rtpie.biome", true);
        open("rtp menu");
        click(22);
        Inventory items = player.getOpenInventory().getTopInventory();
        assertEquals("Biomes", plain(player.getOpenInventory().title()));
        assertEquals("Plains", name(items.getItem(10)));
        assertNull(items.getItem(11)); // there is no forest in this world
        assertEquals(Material.CACTUS, items.getItem(21).getType());
        player.addAttachment(plugin, "rtpie.biome.plains", false);
        server.getScheduler().performTicks(25);
        assertEquals(Material.GRAY_DYE, items.getItem(10).getType());
        Location start = player.getLocation();
        click(21);
        for (int i = 0; i < 100 && player.getLocation().equals(start); i++) {
            Thread.sleep(10);
            server.getScheduler().performTicks(20);
        }
        assertTrue(player.getLocation().getX() < 0);
    }

    @Test
    void aMenuOfYourOwn() {
        write("menus/rtp.yml", """
                menu_title: "&lGo <hotpink>{player}"
                size: 9
                places: { slots: ["0-1", 3], unlocked: { display_name: "&c{title}", click_commands: "[rtp]" } }
                items:
                  mine: { world: old_mine, slot: 4, material: iron_pickaxe, display_name: "#ff69b4Mine", lore: ["{world} {cooldown} {cost} {permission}"] }
                  hidden: { material: diamond, slot: 8, view_requirement: { requirements: { rank: { type: has permission, permission: vip } } } }
                  own: { material: emerald, slot: 7, left_click_commands: ["[message] &aHi {player}", "[close]"] }
                  filler: { material: glass_pane, slots: 0-8, display_name: " " }
                """);
        Inventory items = open("rtp menu");
        assertEquals("Go Steve", plain(player.getOpenInventory().title()));
        assertEquals(NamedTextColor.RED, items.getItem(0).getItemMeta().displayName().color());
        assertEquals("Nether", name(items.getItem(1)));
        assertEquals(Material.GLASS_PANE, items.getItem(3).getType()); // the mine has an item of its own
        assertEquals(TextColor.color(0xff69b4), items.getItem(4).getItemMeta().displayName().color());
        assertEquals("old_mine 5m 0 rtpie.world.old_mine", plain(items.getItem(4).lore().getFirst()));
        assertEquals(Material.GLASS_PANE, items.getItem(8).getType());
        click(7);
        assertEquals("Hi Steve\n", player.messages());
        assertFalse(Menu.isOpen(player));
    }

    @Test
    void moreWorldsThanSlotsMakePages() {
        for (int i = 0; i < 8; i++) server.addFlatWorld("extra" + i);
        Inventory items = open("rtp menu");
        assertNull(items.getItem(18));
        click(26);
        assertEquals("Extra4", name(items.getItem(10)));
        assertNull(items.getItem(26));
        click(18);
        assertEquals("Overworld", name(items.getItem(10)));
    }

    @Test
    void rtpAloneOpensItIfTheOwnerWantsThat() {
        write("config.yml", "menu-on-rtp: true\ndefaults: { delay: 0 }");
        open("rtp");
        player.closeInventory();
        player.performCommand("rtp old_mine");
        assertEquals("old_mine", player.getWorld().getName());
        player.addAttachment(plugin, "rtpie.use", false);
        player.performCommand("rtp menu");
        assertFalse(Menu.isOpen(player));
    }

    @Test
    void itClosesWithThePlugin() {
        open("rtp menu");
        server.getPluginManager().disablePlugin(plugin);
        assertFalse(Menu.isOpen(player));
    }

    @Test
    void theExampleStaysDeleted() {
        File example = new File(plugin.getDataFolder(), "menus/biomes.yml");
        assertTrue(example.delete());
        assertTrue(plugin.reload());
        assertFalse(example.exists());
        assertEquals(List.of("menus/rtp.yml: there is no menu called 'biomes' for [menu]"), plugin.problems().stream().filter(one -> one.startsWith("menus")).toList());
    }

    @Test
    void mistakesAreNamed() {
        List<String> problems = new ArrayList<>();
        Layout.read(YamlConfiguration.loadConfiguration(new StringReader("""
                size: 10
                colour: red
                items:
                  a: { material: nonsense, slot: 60, world: nowhere, click_commands: "[fly]" }
                  b: { biome: dessert, slot: 1, nmae: x }
                """)), problems);
        for (String part : List.of("size has to be", "called 'colour'", "no item called 'nonsense'", "'60' is not a slot", "no world called 'nowhere'",
                "'[fly]' has to start", "no biome called 'dessert'", "called 'nmae'")) {
            assertTrue(problems.stream().anyMatch(problem -> problem.contains(part)), part + " " + problems);
        }
    }
}
