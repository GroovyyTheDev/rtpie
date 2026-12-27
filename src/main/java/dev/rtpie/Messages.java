package dev.rtpie;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The texts in messages.yml, with everything that {@link Text} reads. Placeholders are written as {@code <world>}.
 */
public final class Messages {

    private final YamlConfiguration bundled;
    private volatile YamlConfiguration file;

    Messages(RTPiePlugin plugin) {
        bundled = YamlConfiguration.loadConfiguration(new InputStreamReader(
                Objects.requireNonNull(plugin.getResource("messages.yml")), StandardCharsets.UTF_8));
        file = bundled;
    }

    /** Texts that are not in the file, because it is from an older version, come from the bundled one. */
    void use(YamlConfiguration messages) {
        messages.setDefaults(bundled);
        file = messages;
    }

    /** The one-argument getString falls back to the bundled file, the two-argument one does not. */
    private String text(String key) {
        String value = file.getString(key);
        return value == null ? "" : value;
    }

    /** {@code pairs} are placeholder names and values: "world", "nether", "time", "5s". */
    public Component component(String key, String... pairs) {
        return parse(text(key), pairs);
    }

    public Component parse(String text, String... pairs) {
        List<TagResolver> resolvers = new ArrayList<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            resolvers.add(Placeholder.unparsed(pairs[i], pairs[i + 1]));
        }
        return Text.parse(text, resolvers.toArray(new TagResolver[0]));
    }

    public boolean has(String key) {
        return !text(key).isEmpty();
    }

    /** Sends a message with the prefix. Empty messages are skipped, so any of them can be turned off. */
    public void send(CommandSender to, String key, String... pairs) {
        if (has(key)) to.sendMessage(parse(text("prefix") + text(key), pairs));
    }

    /** The same without the prefix, for one of several lines. */
    public void line(CommandSender to, String key, String... pairs) {
        if (has(key)) to.sendMessage(component(key, pairs));
    }
}
