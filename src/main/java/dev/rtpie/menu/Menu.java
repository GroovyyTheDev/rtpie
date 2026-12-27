package dev.rtpie.menu;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.rtpie.RTPiePlugin;
import dev.rtpie.Text;
import dev.rtpie.TimeFormat;
import dev.rtpie.config.Config;
import dev.rtpie.config.Rules;
import dev.rtpie.hooks.Money;
import dev.rtpie.hooks.Values;
import dev.rtpie.menu.Layout.Goal;
import dev.rtpie.menu.Layout.State;
import dev.rtpie.teleport.Teleports.Cause;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandException;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** A menu a player has open. The file it is made from says what is in it. */
final class Menu implements InventoryHolder {

    /** What is in a slot. The goal is null for items that lead nowhere. */
    private record Shown(MenuItem look, @Nullable Goal goal) {
    }

    /** What the files write as {title} becomes the tag {@code <rtpie_title>}, so nothing in a value is read again. */
    private static final Pattern VALUE = Pattern.compile("\\{(title|world|biome|permission|time|cooldown|cost|player|page|pages)}");

    private final RTPiePlugin plugin;
    private final Player player;
    private final Layout layout;
    private final Inventory inventory;
    private final Shown[] shown;
    private int page;
    /** The page the items in the menu were made for, because {page} can be in their texts. */
    private int drawnPage;
    private int pages = 1;
    private final Map<World, List<NamespacedKey>> biomes = new HashMap<>();

    private Menu(RTPiePlugin plugin, Player player, Layout layout) {
        this.plugin = plugin;
        this.player = player;
        this.layout = layout;
        shown = new Shown[layout.size()];
        inventory = Bukkit.createInventory(this, layout.size(), text(layout.title(), null));
    }

    static void open(RTPiePlugin plugin, Player player, Layout layout) {
        Menu menu = new Menu(plugin, player, layout);
        menu.draw();
        player.openInventory(menu.inventory);
        // cooldowns end, ranks are bought, and values of other plugins change
        player.getScheduler().runAtFixedRate(plugin, task -> {
            if (menu.isOpen()) menu.draw();
            else task.cancel();
        }, null, 20, 20);
    }

    private boolean isOpen() {
        return isOpen(player) && player.getOpenInventory().getTopInventory().getHolder() == this;
    }

    /** Whether a player looks at any menu of RTPie. */
    static boolean isOpen(Player player) {
        Inventory top = player.getOpenInventory().getTopInventory();
        return top != null && top.getHolder() instanceof Menu;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    private void draw() {
        int pagesBefore = pages;
        Shown[] now = new Shown[shown.length];
        List<Goal> worlds = layout.worldSlots().isEmpty() ? List.of() : worlds();
        int perPage = layout.worldSlots().size();
        pages = layout.pages(worlds.size());
        page = Math.min(page, pages - 1);
        for (int i = 0; i < perPage && page * perPage + i < worlds.size(); i++) {
            Goal goal = worlds.get(page * perPage + i);
            Shown item = new Shown(layout.looks().get(state(goal)), goal);
            if (visible(item)) now[layout.worldSlots().get(i)] = item;
        }
        for (Layout.Placed place : layout.items()) {
            if (place.page() != 0 && place.page() != page + 1) continue;
            Goal goal = place.goal();
            if (goal != null && !exists(goal)) continue;
            Shown item = new Shown(place.looks().get(goal == null ? State.UNLOCKED : state(goal)), goal);
            if (!visible(item)) continue;
            for (int slot : place.slots()) {
                if (now[slot] == null) now[slot] = item;
            }
        }
        boolean turned = page != drawnPage || pages != pagesBefore;
        for (int slot = 0; slot < now.length; slot++) {
            Shown item = now[slot];
            if (item == null) inventory.setItem(slot, null);
            else if (turned || !item.equals(shown[slot]) || item.look.isLive()) inventory.setItem(slot, item(item));
            shown[slot] = item;
        }
        drawnPage = page;
    }

    /**
     * The worlds that no item is for. One that only leads to another is not a place of its own, and one that is off in
     * config.yml may be nothing that players should know about.
     */
    private List<Goal> worlds() {
        return Bukkit.getWorlds().stream().filter(world -> layout.everyWorld() || plugin.isOn(world) || plugin.isTurnedOff(world)).map(World::getName)
                .filter(world -> layout.everyWorld() || plugin.config().destination(world).equalsIgnoreCase(world))
                .filter(world -> !layout.hasItemFor(world)).map(world -> new Goal(world, null)).toList();
    }

    private @Nullable World asked(Goal goal) {
        return goal.world() == null ? player.getWorld() : Bukkit.getWorld(goal.world());
    }

    /** The world that a click leads to, or null if there is none. */
    private @Nullable World world(Goal goal) {
        World asked = asked(goal);
        return asked == null || layout.everyWorld() ? asked : Bukkit.getWorld(plugin.config().destination(asked.getName()));
    }

    /** A biome that is not in the world has no item there, so one menu can have those of all worlds. */
    private boolean exists(Goal goal) {
        World world = world(goal);
        return world != null && (goal.biome() == null || biomes.computeIfAbsent(world, this::biomes).contains(goal.biome()));
    }

    private List<NamespacedKey> biomes(World world) {
        return plugin.finder().biomes(world, plugin.config().rules(world.getName(), player).search());
    }

    private State state(Goal goal) {
        World asked = asked(goal);
        World world = world(goal);
        if (asked == null || world == null || !plugin.isOn(asked) || !plugin.isOn(world)) return State.CLOSED;
        if (layout.everyWorld()) return State.UNLOCKED;
        if (!plugin.teleports().mayGo(player, asked, world, goal.world() != null, goal.biome())) return State.LOCKED;
        return plugin.teleports().waiting(player, world) > 0 ? State.WAITING : State.UNLOCKED;
    }

    private boolean visible(Shown item) {
        if (item.goal == null) {
            if (item.look.does(Action.Type.PREVIOUS) && page == 0) return false;
            if (item.look.does(Action.Type.NEXT) && page + 1 >= pages) return false;
        }
        return item.look.view().met(player, text -> plain(text, item.goal));
    }

    private ItemStack item(Shown item) {
        MenuItem look = item.look;
        ItemStack stack = stack(look.material() == null ? null : plain(look.material(), item.goal), item.goal);
        stack.setAmount(look.amount());
        stack.editMeta(meta -> {
            if (look.name() != null) meta.displayName(upright(text(look.name(), item.goal)));
            meta.lore(look.lore().stream().map(line -> upright(text(line, item.goal))).toList());
            if (look.glow()) meta.setEnchantmentGlintOverride(true);
            if (look.modelData() != null) meta.setCustomModelData(look.modelData());
            if (look.model() != null) meta.setItemModel(look.model());
            meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP, ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_DYE);
        });
        return stack;
    }

    private ItemStack stack(@Nullable String material, @Nullable Goal goal) {
        if (material == null) return new ItemStack(icon(goal));
        if (MenuItem.isHead(material)) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            head.editMeta(SkullMeta.class, meta -> meta.setPlayerProfile(profile(material.substring(material.indexOf('-') + 1), material.startsWith("base"))));
            return head;
        }
        Material found = Material.matchMaterial(material);
        return new ItemStack(found == null || !found.isItem() || found.isAir() ? Material.STONE : found);
    }

    private Material icon(@Nullable Goal goal) {
        World world = goal == null ? null : world(goal);
        if (world == null) return Material.STONE;
        return switch (world.getEnvironment()) {
            case NETHER -> Material.NETHERRACK;
            case THE_END -> Material.END_STONE;
            default -> Material.GRASS_BLOCK;
        };
    }

    private @Nullable PlayerProfile profile(String value, boolean texture) {
        if (texture) {
            PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)));
            profile.setProperty(new ProfileProperty("textures", value));
            return profile;
        }
        if (value.equalsIgnoreCase(player.getName())) return player.getPlayerProfile();
        return value.matches("\\w{1,16}") ? Bukkit.createProfile(value) : null;
    }

    /** The game writes the texts of items in italics unless they say otherwise. */
    private static Component upright(Component text) {
        return text.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    private Component text(String written, @Nullable Goal goal) {
        TagResolver[] tags = written.indexOf('{') < 0 ? new TagResolver[0] : values(goal).entrySet().stream()
                .map(value -> Placeholder.unparsed("rtpie_" + value.getKey(), value.getValue())).toArray(TagResolver[]::new);
        return Text.parse(Values.fill(player, VALUE.matcher(written).replaceAll("<rtpie_$1>"), Text::looksOnly), tags);
    }

    /** For commands and permissions. */
    private String plain(String written, @Nullable Goal goal) {
        String text = written;
        if (text.indexOf('{') >= 0) {
            for (Map.Entry<String, String> value : values(goal).entrySet()) text = text.replace("{" + value.getKey() + "}", value.getValue());
        }
        return Values.fill(player, text, value -> value.replaceAll("§.|[\\r\\n]", ""));
    }

    private Map<String, String> values(@Nullable Goal goal) {
        World world = world(goal == null ? new Goal(null, null) : goal);
        NamespacedKey biome = goal == null ? null : goal.biome();
        String worldName = world == null ? "" : world.getName();
        String biomeName = biome == null ? "" : biome.asMinimalString();
        Config config = plugin.config();
        Rules rules = config.rules(worldName, player);
        Money money = rules.cost() > 0 ? plugin.money() : null;
        String title = biome != null ? title(biome.getKey()) : world != null ? title(world) : "";
        return Map.of("title", title, "world", worldName, "biome", biomeName,
                "permission", biome != null ? "rtpie.biome." + biomeName : "rtpie.world." + worldName,
                "time", TimeFormat.format(world == null ? 0 : plugin.teleports().waiting(player, world)),
                "cooldown", TimeFormat.format(rules.cooldown() * 1000L), "cost", money == null ? "0" : money.format(rules.cost()),
                "player", player.getName(), "page", String.valueOf(page + 1), "pages", String.valueOf(pages));
    }

    /** The three worlds that every server has are called what players call them. */
    private static String title(World world) {
        String main = Bukkit.getWorlds().getFirst().getName();
        String name = world.getName();
        if (name.equals(main)) return "Overworld";
        if (name.equals(main + "_nether")) return "Nether";
        return name.equals(main + "_the_end") ? "The End" : title(name);
    }

    /** "Cherry Grove" for cherry_grove. */
    private static String title(String name) {
        return Arrays.stream(name.substring(name.lastIndexOf('/') + 1).split("[_ ]+")).filter(word -> !word.isEmpty())
                .map(word -> Character.toUpperCase(word.charAt(0)) + word.substring(1)).collect(Collectors.joining(" "));
    }

    void click(int slot, ClickType type) {
        Shown clicked = slot < 0 || slot >= shown.length ? null : shown[slot];
        List<Action> actions = clicked == null ? null : clicked.look.clicks().get(type);
        // one at a time, in all menus, or something for one use could be taken several times before its commands have run
        if (actions == null || actions.isEmpty() || !plugin.menus().clicking.add(player.getUniqueId())) return;
        Runnable done = () -> plugin.menus().clicking.remove(player.getUniqueId());
        // not while the server still works on the click
        boolean comes = player.getScheduler().execute(plugin, () -> {
            try {
                if (isOpen() && visible(clicked)) {
                    boolean allowed = clicked.look.click().met(player, text -> plain(text, clicked.goal));
                    for (Action action : allowed ? actions : clicked.look.click().otherwise()) run(action, clicked.goal);
                }
                if (isOpen()) draw();
            } finally {
                // after the commands of the console, which wait there as well
                Bukkit.getGlobalRegionScheduler().execute(plugin, done);
            }
        }, done, 1);
        if (!comes) done.run();
    }

    private void run(Action action, @Nullable Goal goal) {
        switch (action.type()) {
            case PLAYER -> player.performCommand(plain(action.value(), goal));
            case CONSOLE -> {
                String command = plain(action.value(), goal);
                Bukkit.getGlobalRegionScheduler().execute(plugin, () -> console(command));
            }
            case MESSAGE -> player.sendMessage(text(action.value(), goal));
            case BROADCAST -> Bukkit.broadcast(text(action.value(), goal));
            case SOUND -> play(Action.sound(action.value()));
            case MENU -> plugin.menus().open(player, plain(action.value(), goal));
            case CLOSE -> player.closeInventory();
            case RTP -> {
                player.closeInventory();
                NamespacedKey biome = goal == null ? null : goal.biome();
                plugin.teleports().request(player, goal == null ? null : goal.world(), biome == null ? null : biome.toString(), Cause.PLAYER);
            }
            case TOGGLE -> {
                World world = asked(goal == null ? new Goal(null, null) : goal);
                if (!player.hasPermission("rtpie.admin")) plugin.messages().send(player, "no-permission");
                else if (world != null) plugin.turn(player, world, !plugin.isOn(world));
            }
            case NEXT -> page = Math.min(page + 1, pages - 1);
            case PREVIOUS -> page = Math.max(page - 1, 0);
        }
    }

    private void console(String command) {
        try {
            if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command)) plugin.getLogger().warning("There is no command '" + command + "'.");
        } catch (CommandException e) {
            plugin.getLogger().warning("'" + command + "' does not work: " + e.getMessage());
        }
    }

    private void play(@Nullable Sound sound) {
        if (sound != null) player.playSound(sound);
    }
}
