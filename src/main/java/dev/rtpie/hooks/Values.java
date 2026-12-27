package dev.rtpie.hooks;

import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The values of other plugins, if PlaceholderAPI is there. */
public final class Values {

    private static final Pattern PLACEHOLDER = Pattern.compile("%[^%\\s]+%");

    private Values() {
    }

    /** @param change what to do with a value before it goes into the text */
    public static String fill(Player player, String text, UnaryOperator<String> change) {
        if (text.indexOf('%') < 0 || !Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) return text;
        return PLACEHOLDER.matcher(text).replaceAll(match -> {
            String value = PlaceholderAPI.setPlaceholders(player, match.group());
            return Matcher.quoteReplacement(value.equals(match.group()) ? value : change.apply(value));
        });
    }
}
