package dev.rtpie;

import dev.rtpie.command.RTPieCommand;
import dev.rtpie.command.RtpCommand;
import dev.rtpie.config.Config;
import dev.rtpie.config.Rules;
import dev.rtpie.config.WorldSwitches;
import dev.rtpie.hooks.Claims;
import dev.rtpie.hooks.Money;
import dev.rtpie.hooks.Placeholders;
import dev.rtpie.menu.Menus;
import dev.rtpie.search.SpotCache;
import dev.rtpie.search.SpotFinder;
import dev.rtpie.teleport.Cooldowns;
import dev.rtpie.teleport.Teleports;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Marker;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;
import org.yaml.snakeyaml.error.MarkedYAMLException;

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
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class RTPiePlugin extends JavaPlugin {

    private static final Pattern TOP_LEVEL = Pattern.compile("^([\\w-]+):");
    private static final String MONEY_MISSING = "config.yml: teleports cost money, but there is no Vault with an economy, so they are free";

    private volatile Config config = Config.builtIn();
    /** What was wrong in the files when they were last read. */
    private List<String> problems = List.of();
    private Messages messages;
    private WorldSwitches switches;
    private Cooldowns cooldowns;
    private Claims claims;
    private SpotFinder finder;
    private SpotCache cache;
    private Teleports teleports;
    private Menus menus;

    @Override
    public void onEnable() {
        messages = new Messages(this);
        switches = new WorldSwitches(getDataPath().resolve("worlds.txt"), getLogger());
        cooldowns = new Cooldowns(getDataPath().resolve("cooldowns.txt"), getLogger());
        claims = new Claims(getLogger());
        finder = new SpotFinder(this, claims);
        cache = new SpotCache(this, finder, getDataPath().resolve("spots.txt"));
        teleports = new Teleports(this);
        menus = new Menus(this);

        cooldowns.load();
        cache.load();
        if (!switches.load() || !reload()) {
            // guessing could send players into a world the owner turned off
            getLogger().severe("RTPie is not starting. Fix the file and restart the server.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        register("rtp", new RtpCommand(this));
        register("rtpie", new RTPieCommand(this));
        getServer().getPluginManager().registerEvents(new RTPieListener(this), this);
        getServer().getPluginManager().registerEvents(menus, this);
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
        if (menus != null) menus.closeAll();
        if (cache != null) {
            cache.save();
            cache.stop();
        }
        if (cooldowns != null) cooldowns.save(config.longestCooldown());
    }

    /**
     * Reads config.yml, messages.yml and the menus.
     *
     * @return false if one of them is not valid YAML. Nothing changes then, and {@link #problems} says where the mistake is.
     */
    public boolean reload() {
        List<String> broken = new ArrayList<>();
        YamlConfiguration newConfig = read("config.yml", broken);
        YamlConfiguration newMessages = read("messages.yml", broken);
        Map<String, YamlConfiguration> newMenus = readMenus(broken);
        if (newConfig == null || newMessages == null || !broken.isEmpty()) {
            broken.forEach(getLogger()::severe);
            this.problems = broken;
            return false;
        }

        List<String> problems = new ArrayList<>(repeated("config.yml"));
        config = new Config(newConfig, problems);
        for (String world : config.namedWorlds()) {
            // these two are in the file from the start, and a server without them is not a mistake
            if (Bukkit.getWorld(world) == null && !world.equals("world_nether") && !world.equals("world_the_end")) {
                problems.add("a setting names the world '" + world + "', which is not there at the moment");
            }
        }
        switches.clean(Bukkit.getWorlds(), config);
        problems.replaceAll(problem -> "config.yml: " + problem);
        menus.use(newMenus, problems);
        problems.forEach(getLogger()::warning);
        this.problems = problems;
        // the economy may start after this plugin
        Bukkit.getGlobalRegionScheduler().runDelayed(this, task -> {
            if (isMoneyMissing()) getLogger().warning(MONEY_MISSING);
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

    private Map<String, YamlConfiguration> readMenus(List<String> broken) {
        File folder = new File(getDataFolder(), "menus");
        // two of them have a command and are always there, and the other one is only an example
        if (!folder.exists()) saveResource("menus/biomes.yml", false);
        Map<String, YamlConfiguration> read = new TreeMap<>();
        for (String name : List.of(Menus.MAIN, Menus.WORLDS)) read.put(name, read("menus/" + name + ".yml", broken));
        String[] files = folder.list((where, name) -> name.endsWith(".yml"));
        for (String file : files == null ? new String[0] : files) {
            String name = file.substring(0, file.length() - ".yml".length()).toLowerCase(Locale.ROOT);
            if (!read.containsKey(name)) read.put(name, read("menus/" + file, broken));
        }
        return read;
    }

    /** @param broken gets a line that says what is wrong if the file is not valid YAML */
    private @Nullable YamlConfiguration read(String name, List<String> broken) {
        File file = new File(getDataFolder(), name);
        if (!file.exists()) saveResource(name, false);
        YamlConfiguration yaml = new YamlConfiguration();
        if (name.equals("config.yml")) yaml.options().pathSeparator('\u001f'); // the name of a world can have a dot
        try {
            yaml.load(file);
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            broken.add(name + " cannot be read: " + reason(e));
            return null;
        }
    }

    /** The parser says it in up to ten lines, with a part of the file. */
    private static String reason(Exception error) {
        if (error.getCause() instanceof MarkedYAMLException yaml && yaml.getProblemMark() != null) {
            return "line " + (yaml.getProblemMark().getLine() + 1) + ", " + yaml.getProblem();
        }
        return String.valueOf(error.getMessage());
    }

    private boolean isMoneyMissing() {
        return config.hasCost() && money() == null;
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

    /** What is wrong in the files, one line for each mistake. */
    public List<String> problems() {
        return isMoneyMissing() ? Stream.concat(problems.stream(), Stream.of(MONEY_MISSING)).toList() : problems;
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

    public Menus menus() {
        return menus;
    }

    /** Milliseconds until the cooldown of a player ends. A world has its own if the owner wants that. */
    public long cooldown(Player player, String world, Rules rules) {
        return cooldowns.remaining(player.getUniqueId(), config.cooldownPerWorld ? world : null, rules.cooldown());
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
        return world == null || !isOn(world) ? List.of() : finder.biomes(world, config.rules(world.getName(), player).search());
    }

    /** The worlds players can name in a command. */
    public List<World> openWorlds() {
        return Bukkit.getWorlds().stream().filter(this::isOn).toList();
    }

    /** Whether there are random teleports in a world. If not, nobody gets there, whatever their permissions are. */
    public boolean isOn(World world) {
        return switches.isOn(world, config);
    }

    /** Off because of a command, and not because of config.yml. */
    public boolean isTurnedOff(World world) {
        return switches.isTurnedOff(world, config);
    }

    /** Turns the random teleports in a world on or off, also for players who are waiting for one. */
    public void turn(CommandSender by, World world, boolean on) {
        boolean saved = switches.turn(world, config, on);
        if (on) cache.watch(world);
        else cache.forget(world);
        messages.send(by, on ? "world-on" : "world-off", "world", world.getName());
        if (!saved) messages.send(by, "world-not-saved");
        getLogger().info(by.getName() + " turned " + (on ? "on" : "off") + " the random teleports in " + world.getName());
    }

    /** 10000000 instead of 1.0E7. */
    public static String plain(double number) {
        return BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }
}
