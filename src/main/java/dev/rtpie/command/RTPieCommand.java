package dev.rtpie.command;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.TimeFormat;
import dev.rtpie.config.Rules;
import dev.rtpie.config.SearchRules;
import dev.rtpie.menu.Menus;
import dev.rtpie.teleport.Teleports.Cause;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** {@code /rtpie send|enable|disable|worlds|info|reset|reload}, for admins and command blocks. */
public final class RTPieCommand implements TabExecutor {

    /** More would fill the whole chat. */
    private static final int MAX_PROBLEMS = 8;

    private final RTPiePlugin plugin;

    public RTPieCommand(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        switch (args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT)) {
            case "send" -> send(sender, args);
            case "enable" -> turn(sender, args, true);
            case "disable" -> turn(sender, args, false);
            case "worlds" -> worlds(sender);
            case "info" -> info(sender, args);
            case "reset" -> reset(sender, args);
            case "reload" -> reload(sender);
            default -> help(sender);
        }
        return true;
    }

    private void help(CommandSender sender) {
        line(sender, "RTPie", plugin.getPluginMeta().getVersion());
        line(sender, "/rtp [world] [biome]", "teleport to a random place");
        line(sender, "/rtp menu", "choose where to go");
        line(sender, "/rtpie send <player> [world]", "teleport someone else, without delay, cooldown or cost");
        line(sender, "/rtpie disable <world>", "nobody can teleport there, until you use /rtpie enable <world>");
        line(sender, "/rtpie worlds", "see which worlds are on, and click to change that");
        line(sender, "/rtpie info [world]", "what the settings work out to, and a test search");
        line(sender, "/rtpie reset <player>", "end someone's cooldown");
        line(sender, "/rtpie reload", "read the files again, and see what is wrong in them");
    }

    private void reload(CommandSender sender) {
        if (!plugin.reload()) {
            plugin.messages().send(sender, "reload-failed");
        } else if (plugin.problems().isEmpty()) {
            plugin.messages().send(sender, "reloaded");
            return;
        } else {
            plugin.messages().send(sender, "reloaded-problems", "count", String.valueOf(plugin.problems().size()));
        }
        List<String> problems = plugin.problems();
        for (String problem : problems.subList(0, Math.min(MAX_PROBLEMS, problems.size()))) plugin.messages().line(sender, "problem", "problem", problem);
        if (problems.size() > MAX_PROBLEMS) plugin.messages().line(sender, "more-problems", "count", String.valueOf(problems.size() - MAX_PROBLEMS));
    }

    private void turn(CommandSender sender, String[] args, boolean on) {
        World world = args.length < 2 ? null : Bukkit.getWorld(args[1]);
        if (args.length < 2) help(sender);
        else if (world == null) plugin.messages().send(sender, "unknown-world", "world", args[1]);
        else plugin.turn(sender, world, on);
    }

    private void worlds(CommandSender sender) {
        if (sender instanceof Player player) {
            plugin.menus().open(player, Menus.WORLDS);
            return;
        }
        for (World world : Bukkit.getWorlds()) line(sender, world.getName(), state(world));
    }

    private String state(World world) {
        if (plugin.isOn(world)) return "on";
        return plugin.isTurnedOff(world) ? "turned off with /rtpie disable" : "turned off in config.yml";
    }

    private void send(CommandSender sender, String[] args) {
        if (args.length < 2) {
            help(sender);
            return;
        }
        Player player = Bukkit.getPlayerExact(args[1]);
        if (player == null) {
            plugin.messages().send(sender, "player-not-found", "player", args[1]);
            return;
        }
        String world = args.length > 2 ? args[2] : null;
        if (world != null && Bukkit.getWorld(world) == null) {
            plugin.messages().send(sender, "unknown-world", "world", world);
            return;
        }
        World asked = world == null ? player.getWorld() : Bukkit.getWorld(world);
        World leadsTo = Bukkit.getWorld(plugin.config().destination(asked.getName()));
        if (!plugin.isOn(asked) || leadsTo != null && !plugin.isOn(leadsTo)) {
            plugin.messages().send(sender, "world-disabled", "world", asked.getName());
            return;
        }
        player.getScheduler().execute(plugin, () -> plugin.teleports().request(player, world, null, Cause.SENT), null, 1);
        plugin.messages().send(sender, "sent-player", "player", player.getName());
    }

    private void reset(CommandSender sender, String[] args) {
        if (args.length < 2) {
            help(sender);
            return;
        }
        // only names the server knows: looking up others would ask Mojang and hold up the server
        OfflinePlayer online = Bukkit.getPlayerExact(args[1]);
        OfflinePlayer player = online != null ? online : Bukkit.getOfflinePlayerIfCached(args[1]);
        if (player == null) {
            plugin.messages().send(sender, "player-not-found", "player", args[1]);
            return;
        }
        plugin.cooldowns().reset(player.getUniqueId());
        plugin.messages().send(sender, "cooldown-reset", "player", args[1]);
    }

    private void info(CommandSender sender, String[] args) {
        Player player = sender instanceof Player p ? p : null;
        World asked = args.length > 1 ? Bukkit.getWorld(args[1]) : player != null ? player.getWorld() : Bukkit.getWorlds().getFirst();
        World world = asked == null ? null : Bukkit.getWorld(plugin.config().destination(asked.getName()));
        if (world == null) {
            plugin.messages().send(sender, "unknown-world", "world", asked == null ? args[1] : plugin.config().destination(asked.getName()));
            return;
        }
        Location at = player == null ? null : player.getLocation();
        Rules rules = plugin.config().rules(world.getName(), player);
        SearchRules search = rules.search();

        line(sender, "World", asked.getName() + (asked.equals(world) ? "" : ", leads to " + world.getName())
                + (plugin.isOn(asked) && plugin.isOn(world) ? "" : " (" + state(plugin.isOn(asked) ? world : asked) + ")"));
        line(sender, "Area", plugin.finder().describeArea(world, search, at));
        if (!search.allowedBiomes().isEmpty()) line(sender, "Only in", names(search.allowedBiomes()));
        if (!search.blockedBiomes().isEmpty()) line(sender, "Never in", names(search.blockedBiomes()));
        line(sender, "Players", "wait " + rules.delay() + "s, again after " + TimeFormat.format(rules.cooldown() * 1000L) + (plugin.config().cooldownPerWorld ? " in this world" : "")
                + (rules.cost() > 0 ? ", pay " + RTPiePlugin.plain(rules.cost()) + (plugin.money() == null ? " (free: there is no economy)" : "") : "")
                + (rules.freeFall() > 0 ? ", fall " + rules.freeFall() + " blocks" : ""));
        if (sender.hasPermission("rtpie.bypass.cooldown")) line(sender, "You", "skip the cooldown (rtpie.bypass.cooldown), players do not");
        line(sender, "Claims", !plugin.config().avoidClaims ? "not looked at (avoid-claims is off)"
                : plugin.claims().names().isEmpty() ? "no supported claim plugin installed" : String.join(", ", plugin.claims().names()));
        line(sender, "Ready spots", plugin.cache().size(world, search) + " of " + plugin.cache().target(world, search));

        long start = System.nanoTime();
        plugin.finder().find(world, search, at, true).whenComplete((result, error) -> {
            long millis = (System.nanoTime() - start) / 1_000_000;
            if (error != null) {
                line(sender, "Test search", "failed: " + error);
                return;
            }
            Location spot = result.spot();
            line(sender, "Test search", (spot == null ? "nothing" : "found " + spot.getBlockX() + " " + spot.getBlockY() + " " + spot.getBlockZ())
                    + " in " + millis + " ms, looked at " + result.chunks() + (result.chunks() == 1 ? " chunk" : " chunks"));
            if (!result.misses().isEmpty()) line(sender, "Turned down", RTPiePlugin.describe(result));
        });
    }

    private static String names(Set<NamespacedKey> biomes) {
        return biomes.stream().map(NamespacedKey::asMinimalString).sorted().collect(Collectors.joining(", "));
    }

    private void line(CommandSender to, String name, String value) {
        to.sendMessage(plugin.messages().parse("<gray><name>: <white><value>", "name", name, "value", value));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        String first = args[0].toLowerCase(Locale.ROOT);
        List<String> options = switch (args.length) {
            case 1 -> List.of("send", "enable", "disable", "worlds", "info", "reset", "reload");
            case 2 -> switch (first) {
                case "send", "reset" -> Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
                case "enable" -> Bukkit.getWorlds().stream().filter(world -> !plugin.isOn(world)).map(World::getName).toList();
                case "disable" -> plugin.openWorlds().stream().map(World::getName).toList();
                case "info" -> Bukkit.getWorlds().stream().map(World::getName).toList();
                default -> List.of();
            };
            case 3 -> first.equals("send") ? Bukkit.getWorlds().stream().map(World::getName).toList() : List.of();
            default -> List.of();
        };
        return StringUtil.copyPartialMatches(args[args.length - 1], options, new ArrayList<>());
    }
}
