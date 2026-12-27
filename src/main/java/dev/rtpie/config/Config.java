package dev.rtpie.config;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Everything in config.yml, read once. A reload makes a new one, so whoever holds a config sees one consistent set of
 * settings, on any thread.
 * <p>
 * {@code defaults} apply everywhere, {@code worlds.<name>} changes them for a world, and {@code groups.<name>} changes
 * them for players with the permission {@code rtpie.group.<name>}.
 */
public final class Config {

    private static final List<String> KEYS = List.of("defaults", "worlds", "groups", "per-world-permission", "cooldown-per-world",
            "menu-on-rtp", "ready-spots", "share-land", "avoid-claims", "unsafe-blocks", "landing-protection",
            "cancel-delay-on", "first-join", "respawn", "sounds", "stats");
    private static final List<String> WORLD_KEYS = Stream.concat(Stream.of("enabled", "permission", "redirect"), Rules.KEYS.stream()).toList();

    private record WorldEntry(boolean enabled, boolean permission, String redirect, Rules rules) {
    }

    private record Group(String permission, ConfigurationSection section, Rules rules) {
    }

    public final boolean perWorldPermission;
    public final boolean cooldownPerWorld;
    /** Whether /rtp alone opens the menu. */
    public final boolean menuOnRtp;
    /** How many spots are kept ready for every area, 0 for none. */
    public final int readySpots;
    public final boolean shareLand;
    public final boolean avoidClaims;
    public final Set<Material> unsafeBlocks;
    public final int landingProtection;
    public final boolean cancelOnMove;
    public final boolean cancelOnDamage;
    public final boolean firstJoin;
    public final String firstJoinWorld;
    public final boolean respawn;
    public final boolean respawnRespectsBed;
    public final boolean stats;
    public final String countdownSound;
    public final String arriveSound;

    private final Rules defaults;
    private final Map<String, WorldEntry> worlds = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final List<Group> groups = new ArrayList<>();
    /** For every world: the rules for each group in order, then the rules for players in none of them. */
    private final Map<String, Rules[]> resolved = new ConcurrentHashMap<>();

    /** @param problems gets a line for everything in the file that makes no sense */
    public Config(ConfigurationSection root, List<String> problems) {
        Reader reader = new Reader(root, problems);
        reader.onlyKnows(KEYS);

        ConfigurationSection defaultSection = root.getConfigurationSection("defaults");
        defaults = defaultSection == null ? Rules.DEFAULT : rules(defaultSection, Rules.DEFAULT, Rules.KEYS, problems);

        for (String key : List.of("defaults", "worlds", "groups")) {
            if (reader.has(key) && !reader.hasSection(key)) reader.problem(key, "this does nothing, the settings go on lines of their own below it");
        }
        reader.onlyKnows("cancel-delay-on", "move", "damage");
        reader.onlyKnows("first-join", "enabled", "world");
        reader.onlyKnows("respawn", "enabled", "respect-bed");
        reader.onlyKnows("sounds", "countdown", "arrive");

        for (ConfigurationSection world : children(root, "worlds", problems)) {
            Rules rules = rules(world, defaults, WORLD_KEYS, problems);
            Reader section = new Reader(world, problems);
            worlds.put(world.getName(), new WorldEntry(section.flag("enabled", true), section.flag("permission", false), section.text("redirect", ""), rules));
        }
        for (ConfigurationSection group : children(root, "groups", problems)) {
            // the real rules depend on the world, these are for the problems and the questions below
            Rules rules = rules(group, defaults, Rules.KEYS, problems);
            groups.add(new Group("rtpie.group." + group.getName(), group, rules));
        }

        perWorldPermission = reader.flag("per-world-permission", false);
        // new servers have it on in their file, and those from before 1.4.0 stay as they were
        cooldownPerWorld = reader.flag("cooldown-per-world", false);
        menuOnRtp = reader.flag("menu-on-rtp", false);
        readySpots = reader.whole("ready-spots", 5, 0, 100);
        shareLand = reader.flag("share-land", true);
        avoidClaims = reader.flag("avoid-claims", true);
        unsafeBlocks = EnumSet.noneOf(Material.class);
        for (String name : reader.texts("unsafe-blocks")) {
            Material block = Material.matchMaterial(name.trim());
            if (block == null || !block.isBlock()) reader.problem("unsafe-blocks", "there is no block '" + name + "', skipping it");
            else unsafeBlocks.add(block);
        }
        landingProtection = reader.whole("landing-protection", 5, 0, 60);
        cancelOnMove = reader.flag("cancel-delay-on.move", true);
        cancelOnDamage = reader.flag("cancel-delay-on.damage", true);
        firstJoin = reader.flag("first-join.enabled", false);
        firstJoinWorld = reader.text("first-join.world", "world");
        respawn = reader.flag("respawn.enabled", false);
        respawnRespectsBed = reader.flag("respawn.respect-bed", true);
        stats = reader.flag("stats", true);
        countdownSound = reader.text("sounds.countdown", "");
        arriveSound = reader.text("sounds.arrive", "");
    }

    private static Rules rules(ConfigurationSection section, Rules base, List<String> keys, List<String> problems) {
        Reader reader = new Reader(section, problems);
        reader.onlyKnows(keys);
        return base.with(reader);
    }

    /** The named sections below a key. An entry without anything in it ("world: {}") counts too. */
    private static List<ConfigurationSection> children(ConfigurationSection root, String key, List<String> problems) {
        ConfigurationSection parent = root.getConfigurationSection(key);
        if (parent == null) return List.of();
        List<ConfigurationSection> found = new ArrayList<>();
        for (String name : parent.getKeys(false)) {
            ConfigurationSection child = parent.getConfigurationSection(name);
            if (child == null) new Reader(parent, problems).problem(name, "'" + parent.get(name) + "' does nothing here, its settings go on lines of their own below it");
            found.add(child != null ? child : parent.createSection(name));
        }
        return found;
    }

    /** The rules for a player in a world, or for someone in no group when the player is null. */
    public Rules rules(String world, @Nullable Player player) {
        Rules[] byGroup = resolved.computeIfAbsent(world, this::resolve);
        if (player != null) {
            for (int i = 0; i < groups.size(); i++) {
                if (player.hasPermission(groups.get(i).permission)) return byGroup[i];
            }
        }
        return byGroup[groups.size()];
    }

    private Rules[] resolve(String name) {
        WorldEntry world = worlds.get(name);
        Rules rules = world == null ? defaults : world.rules;
        Rules[] all = new Rules[groups.size() + 1];
        for (int i = 0; i < groups.size(); i++) all[i] = rules.with(new Reader(groups.get(i).section, new ArrayList<>()));
        all[groups.size()] = rules;
        return all;
    }

    /**
     * What the file says, which a command can change. Worlds that are not listed work with the defaults, but not the End:
     * players could skip the stronghold.
     */
    public boolean isEnabled(World world) {
        WorldEntry entry = worlds.get(world.getName());
        return entry == null ? world.getEnvironment() != World.Environment.THE_END : entry.enabled;
    }

    /** Whether players always need the permission for this world, also when they are already in it. */
    public boolean needsPermission(World world) {
        WorldEntry entry = worlds.get(world.getName());
        return entry != null && entry.permission;
    }

    public boolean isListed(World world) {
        return worlds.containsKey(world.getName());
    }

    /** The world a teleport in this world leads to. Follows a few steps, so chains work and circles end. */
    public String destination(String world) {
        String current = world;
        for (int i = 0; i < 4; i++) {
            WorldEntry entry = worlds.get(current);
            if (entry == null || entry.redirect.isEmpty()) break;
            current = entry.redirect;
        }
        return current;
    }

    /** Every world the file names, to compare with the worlds that exist. */
    public Set<String> namedWorlds() {
        Set<String> names = new java.util.TreeSet<>(worlds.keySet());
        for (WorldEntry entry : worlds.values()) {
            if (!entry.redirect.isEmpty()) names.add(entry.redirect);
        }
        if (firstJoin) names.add(firstJoinWorld);
        return names;
    }

    /** The longest cooldown anywhere, in seconds: older entries cannot matter any more. */
    public int longestCooldown() {
        int longest = defaults.cooldown();
        for (WorldEntry world : worlds.values()) longest = Math.max(longest, world.rules.cooldown());
        for (Group group : groups) longest = Math.max(longest, group.rules.cooldown());
        return longest;
    }

    /** Whether a teleport costs something for anyone. */
    public boolean hasCost() {
        return defaults.cost() > 0 || worlds.values().stream().anyMatch(world -> world.rules.cost() > 0)
                || groups.stream().anyMatch(group -> group.rules.cost() > 0);
    }

    /** An empty file: the built-in values. */
    public static Config builtIn() {
        return new Config(new YamlConfiguration(), new ArrayList<>());
    }
}
