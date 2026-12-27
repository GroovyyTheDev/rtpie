package dev.rtpie.command;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.menu.Menus;
import dev.rtpie.teleport.Teleports;
import dev.rtpie.teleport.Teleports.Cause;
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
import java.util.Locale;

/** {@code /rtp [world] [biome]} and {@code /rtp menu}, for players. */
public final class RtpCommand implements TabExecutor {

    private static final String MENU = "menu";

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
        if (args.length == 0 ? plugin.config().menuOnRtp : isMenu(args)) {
            if (player.hasPermission("rtpie.use")) plugin.menus().open(player, Menus.MAIN);
            else plugin.messages().send(player, "no-permission");
        // the world can be left out: "/rtp desert"
        } else if (args.length == 1 && Bukkit.getWorld(args[0]) == null && mayChoose(player, args[0])) {
            plugin.teleports().request(player, null, args[0], Cause.PLAYER);
        } else {
            plugin.teleports().request(player, args.length > 0 ? args[0] : null, args.length > 1 ? args[1] : null, Cause.PLAYER);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String @NotNull [] args) {
        if (!sender.hasPermission("rtpie.use")) return List.of();
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.addAll(worlds(sender));
            options.add(MENU);
        }
        if (args.length <= 2 && sender instanceof Player player) {
            World world = args.length == 1 ? player.getWorld() : Bukkit.getWorld(args[0]);
            if (world != null) plugin.biomes(world, player).stream().filter(biome -> Teleports.mayChoose(player, biome)).map(NamespacedKey::asMinimalString).forEach(options::add);
        }
        return StringUtil.copyPartialMatches(args[args.length - 1], options, new ArrayList<>());
    }

    /** A world can have that name too. */
    private static boolean isMenu(String[] args) {
        return args[0].equalsIgnoreCase(MENU) && Bukkit.getWorld(args[0]) == null;
    }

    private static boolean mayChoose(Player player, String biome) {
        return Teleports.mayChoose(player, NamespacedKey.fromString(biome.toLowerCase(Locale.ROOT)));
    }

    private List<String> worlds(CommandSender sender) {
        return plugin.openWorlds().stream().filter(world -> plugin.teleports().forbidden(sender, world, world, true) == null)
                .map(World::getName).toList();
    }
}
