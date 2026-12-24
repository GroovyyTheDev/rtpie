package dev.rtpie.hooks;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.TimeFormat;
import dev.rtpie.config.Rules;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * PlaceholderAPI values: %rtpie_cooldown% (seconds left), %rtpie_cooldown_formatted%, %rtpie_ready% and %rtpie_cost%, for
 * /rtp in the world the player is in. Scoreboards read these many times a second.
 */
public final class Placeholders extends PlaceholderExpansion {

    private final RTPiePlugin plugin;

    public Placeholders(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "rtpie";
    }

    @Override
    public @NotNull String getAuthor() {
        return "GroovyyTheDev";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onPlaceholderRequest(@Nullable Player player, @NotNull String name) {
        if (player == null) return "";
        Rules rules = plugin.config().rules(plugin.config().destination(player.getWorld().getName()), player);
        if (name.equals("cost")) return String.valueOf(rules.cost());
        long left = plugin.cooldowns().remaining(player.getUniqueId(), rules.cooldown());
        return switch (name) {
            case "cooldown" -> String.valueOf((left + 999) / 1000);
            case "cooldown_formatted" -> TimeFormat.format(left);
            case "ready" -> String.valueOf(left == 0);
            default -> null;
        };
    }
}
