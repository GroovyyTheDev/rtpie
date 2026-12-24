package dev.rtpie.command;

import dev.rtpie.RTPiePlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.util.StringUtil;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** {@code /rtp [world]}, for players. */
public final class RtpCommand implements TabExecutor {

    private final RTPiePlugin plugin;

    public RtpCommand(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        if (sender instanceof Player player) plugin.teleports().request(player, args.length > 0 ? args[0] : null, false);
        else plugin.messages().send(sender, "players-only");
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        if (args.length != 1) return List.of();
        List<String> worlds = plugin.openWorlds();
        if (plugin.config().perWorldPermission && !sender.hasPermission("rtpie.world.*")) {
            worlds = worlds.stream().filter(world -> sender.hasPermission("rtpie.world." + world)).toList();
        }
        return StringUtil.copyPartialMatches(args[0], worlds, new ArrayList<>());
    }
}
