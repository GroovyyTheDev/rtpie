package dev.rtpie;

import dev.rtpie.command.RTPieCommand;
import dev.rtpie.command.RtpCommand;
import dev.rtpie.config.Config;
import dev.rtpie.hooks.Claims;
import dev.rtpie.hooks.Money;
import dev.rtpie.hooks.Placeholders;
import dev.rtpie.search.SpotCache;
import dev.rtpie.search.SpotFinder;
import dev.rtpie.teleport.Cooldowns;
import dev.rtpie.teleport.Teleports;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class RTPiePlugin extends JavaPlugin {

    private static final Pattern TOP_LEVEL = Pattern.compile("^([\\w-]+):");

    private volatile Config config = Config.builtIn();
    /** What was wrong in config.yml when it was last read. */
    private List<String> problems = List.of();
    private Messages messages;
    private Cooldowns cooldowns;
    private Claims claims;
    private SpotFinder finder;
    private SpotCache cache;
    private Teleports teleports;

    @Override
    public void onEnable() {
        messages = new Messages(this);
        cooldowns = new Cooldowns(getDataPath().resolve("cooldowns.txt"), getLogger());
        claims = new Claims(getLogger());
        finder = new SpotFinder(this, claims);
        cache = new SpotCache(this, finder, getDataPath().resolve("spots.txt"));
        teleports = new Teleports(this);

        cooldowns.load();
        cache.load();
        if (!reload()) {
            // guessing could send players into a world the owner turned off
            getLogger().severe("RTPie is not starting. Fix the file and restart the server.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        register("rtp", new RtpCommand(this));
        register("rtpie", new RTPieCommand(this));
        getServer().getPluginManager().registerEvents(new RTPieListener(this), this);
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) new Placeholders(this).register();
        loadTables();
        new Stats(this, () -> config.stats, this::uses).start();
        Bukkit.getAsyncScheduler().runAtFixedRate(this, task -> cooldowns.save(config.longestCooldown()), 30, 30, TimeUnit.SECONDS);
    }

    /**
     * The server sets up its tables of creatures and blocks when it first needs them, and stands still for up to half a
     * second each time. New chunks need both, so it happens now, while nobody is playing. The marker never enters the world.
     */
    private static void loadTables() {
        World world = Bukkit.getWorlds().getFirst();
        world.createEntity(world.getSpawnLocation(), Marker.class);
        Bukkit.createBlockData(Material.STONE);
    }

    private void register(String name, TabExecutor executor) {
        PluginCommand command = getCommand(name);
        if (command == null) throw new IllegalStateException("plugin.yml has no command " + name);
        command.setExecutor(executor);
        command.setTabCompleter(executor);
    }

    @Override
    public void onDisable() {
        if (cache != null) {
            cache.save();
            cache.stop();
        }
        if (cooldowns != null) cooldowns.save(config.longestCooldown());
    }

    /**
     * Reads config.yml and messages.yml.
     *
     * @return false if one of them is not valid YAML. Nothing changes then, and the console says where the mistake is.
     */
    public boolean reload() {
        YamlConfiguration newConfig = read("config.yml");
        YamlConfiguration newMessages = read("messages.yml");
        if (newConfig == null || newMessages == null) return false;

        List<String> problems = new ArrayList<>(repeated("config.yml"));
        config = new Config(newConfig, problems);
        for (String world : config.namedWorlds()) {
            // these two are in the file from the start, and a server without them is not a mistake
            if (Bukkit.getWorld(world) == null && !world.equals("world_nether") && !world.equals("world_the_end")) {
                problems.add("a setting names the world '" + world + "', which is not there at the moment");
            }
        }
        problems.forEach(problem -> getLogger().warning("config.yml: " + problem));
        this.problems = problems;
        // the economy may start after this plugin
        Bukkit.getGlobalRegionScheduler().runDelayed(this, task -> {
            if (config.hasCost() && money() == null) getLogger().warning("config.yml: teleports cost money, but there is no Vault with an economy, so they are free");
        }, 20);

        for (World world : Bukkit.getWorlds()) {
            if (world.getEnvironment() == World.Environment.THE_END && !config.isListed(world)) {
                getLogger().info("There are no random teleports in " + world.getName() + ", because players could skip the stronghold. "
                        + "To have them, list it below worlds in config.yml like world_the_end, with enabled: true.");
            }
        }

        if (!newConfig.isSet("stats")) {
            getLogger().info("RTPie counts servers and players for its website. What it sends is in the README. To turn it off, add this to config.yml: stats: false");
        }

        messages.use(newMessages);
        claims.load();
        finder.reload();
        cache.restart();
        return true;
    }

    /** YAML only keeps the last of two sections with the same name, without a word. */
    private List<String> repeated(String name) {
        try {
            // not Files.lines(), which stops at a letter that was not saved as UTF-8
            Stream<String> lines = new String(Files.readAllBytes(getDataPath().resolve(name)), StandardCharsets.UTF_8).lines();
            Set<String> seen = new HashSet<>();
            return lines.map(TOP_LEVEL::matcher).filter(Matcher::find).map(line -> line.group(1)).filter(key -> !seen.add(key)).distinct()
                    .map(key -> key + ": is in the file more than once, only the last one counts. Move everything below one of them").toList();
        } catch (IOException e) {
            return List.of(); // it could be read a moment ago
        }
    }

    private @Nullable YamlConfiguration read(String name) {
        File file = new File(getDataFolder(), name);
        if (!file.exists()) saveResource(name, false);
        YamlConfiguration yaml = new YamlConfiguration();
        if (name.equals("config.yml")) yaml.options().pathSeparator('\u001f'); // the name of a world can have a dot
        try {
            yaml.load(file);
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe(name + " cannot be read: " + e.getMessage());
            return null;
        }
    }

    /** For the statistics: which parts of the plugin this server needs. */
    private List<String> uses() {
        List<String> uses = new ArrayList<>(claims.names().stream().map(name -> name.toLowerCase(Locale.ROOT)).toList());
        if (money() != null && config.hasCost()) uses.add("cost");
        if (config.respawn) uses.add("respawn");
        if (config.firstJoin) uses.add("first-join");
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) uses.add("placeholderapi");
        return uses;
    }

    /** The settings in use. A reload replaces them, so take them once and use that for everything that belongs together. */
    public Config config() {
        return config;
    }

    public List<String> problems() {
        return problems;
    }

    public Messages messages() {
        return messages;
    }

    public Cooldowns cooldowns() {
        return cooldowns;
    }

    public Claims claims() {
        return claims;
    }

    /** Null without an economy, and teleports are free then. */
    public @Nullable Money money() {
        return getServer().getPluginManager().isPluginEnabled("Vault") ? Money.find() : null;
    }

    public SpotFinder finder() {
        return finder;
    }

    public SpotCache cache() {
        return cache;
    }

    public Teleports teleports() {
        return teleports;
    }

    /** Why a search turned places down, the most common reason first: "12 wrong biome, 3 inside a claim". */
    public static String describe(SpotFinder.Result result) {
        if (result.misses().isEmpty()) return "nothing";
        return result.misses().entrySet().stream()
                .sorted(Map.Entry.<SpotFinder.Miss, Integer>comparingByValue().reversed())
                .map(miss -> miss.getValue() + " " + miss.getKey().text)
                .collect(Collectors.joining(", "));
    }

    /** The biomes a player can ask for in the world that a teleport from this one leads to. */
    public List<NamespacedKey> biomes(World from, Player player) {
        World world = Bukkit.getWorld(config.destination(from.getName()));
        return world == null || !config.isEnabled(world) ? List.of() : finder.biomes(world, config.rules(world.getName(), player).search());
    }

    /** The worlds players can name in a command. */
    public List<World> openWorlds() {
        return Bukkit.getWorlds().stream().filter(config::isEnabled).toList();
    }

    /** 10000000 instead of 1.0E7. */
    public static String plain(double number) {
        return BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }
}
