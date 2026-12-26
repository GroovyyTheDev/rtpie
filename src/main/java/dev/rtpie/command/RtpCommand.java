package dev.rtpie.command;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.teleport.Teleports;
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
        if (args.length == 1 && Bukkit.getWorld(args[0]) == null && player.hasPermission("rtpie.biome")) {
            plugin.teleports().request(player, null, args[0], false);
        } else {
            plugin.teleports().request(player, args.length > 0 ? args[0] : null, args.length > 1 ? args[1] : null, false);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission("rtpie.use")) return List.of();
        List<String> options = new ArrayList<>();
        if (args.length == 1) options.addAll(worlds(sender));
        if (args.length <= 2 && sender instanceof Player player && player.hasPermission("rtpie.biome")) {
            World world = args.length == 1 ? player.getWorld() : Bukkit.getWorld(args[0]);
            if (world != null) plugin.biomes(world, player).stream().map(NamespacedKey::asMinimalString).forEach(options::add);
        }
        return StringUtil.copyPartialMatches(args[args.length - 1], options, new ArrayList<>());
    }

    private List<String> worlds(CommandSender sender) {
        return plugin.openWorlds().stream().filter(world -> !plugin.config().perWorldPermission || Teleports.mayEnter(sender, world))
                .map(World::getName).toList();
    }
}
