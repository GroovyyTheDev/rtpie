package dev.rtpie.command;

import dev.rtpie.RTPiePlugin;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** {@code /rtp [world] [biome]}, for players. */
public final class RtpCommand implements TabExecutor {

    private final RTPiePlugin plugin;

    public RtpCommand(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!(sender instanceof Player player)) {
            plugin.messages().send(sender, "players-only");
            return true;
        }
        // the world can be left out: "/rtp desert"
        boolean biomeFirst = args.length == 1 && Bukkit.getWorld(args[0]) == null && player.hasPermission("rtpie.biome");
        String world = args.length > 0 && !biomeFirst ? args[0] : null;
        String biome = biomeFirst ? args[0] : args.length > 1 ? args[1] : null;
        plugin.teleports().request(player, world, biome, false);
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) options.addAll(worlds(sender));
        if (args.length <= 2 && sender instanceof Player player && player.hasPermission("rtpie.biome")) {
            World world = args.length == 1 ? player.getWorld() : Bukkit.getWorld(args[0]);
            if (world != null) plugin.biomes(world, player).stream().map(NamespacedKey::asMinimalString).forEach(options::add);
        }
        return StringUtil.copyPartialMatches(args[args.length - 1], options, new ArrayList<>());
    }

    private List<String> worlds(CommandSender sender) {
        List<String> worlds = plugin.openWorlds();
        if (plugin.config().perWorldPermission && !sender.hasPermission("rtpie.world.*")) {
            worlds = worlds.stream().filter(world -> sender.hasPermission("rtpie.world." + world)).toList();
        }
        return worlds;
    }
}
