package dev.rtpie.config;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.block.Biome;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Reads one section of config.yml. A value that is missing gives the fallback; a value that makes no sense gives the
 * fallback too, and a line for the console that names the setting and says what was wrong with it.
 */
final class Reader {

    private final ConfigurationSection section;
    private final List<String> problems;

    Reader(ConfigurationSection section, List<String> problems) {
        this.section = section;
        this.problems = problems;
    }

    boolean has(String key) {
        return section.isSet(key);
    }

    boolean hasSection(String key) {
        return section.isConfigurationSection(key);
    }

    void problem(String key, String what) {
        String path = section.getCurrentPath();
        problems.add((path == null || path.isEmpty() ? key : path + "." + key) + ": " + what);
    }

    /** Reports settings that do not exist, which is what a typo looks like. */
    void onlyKnows(Collection<String> keys) {
        for (String key : section.getKeys(false)) {
            if (!keys.contains(key)) problem(key, "there is no such setting, it does nothing");
        }
    }

    double number(String key, double fallback, double min, double max) {
        if (!has(key)) return fallback;
        Object value = section.get(key);
        double number;
        try {
            number = value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            problem(key, "'" + value + "' is not a number, using " + text(fallback));
            return fallback;
        }
        if (number >= min && number <= max) return number;
        double nearest = number > max ? max : min;
        problem(key, text(number) + " is not between " + text(min) + " and " + text(max) + ", using " + text(nearest));
        return nearest;
    }

    int whole(String key, int fallback, int min, int max) {
        return (int) number(key, fallback, min, max);
    }

    @Nullable Integer wholeOrAuto(String key, @Nullable Integer fallback) {
        if (!has(key)) return fallback;
        if ("auto".equalsIgnoreCase(section.getString(key))) return null;
        return whole(key, 0, -4096, 4096);
    }

    boolean flag(String key, boolean fallback) {
        if (!has(key)) return fallback;
        if (section.isBoolean(key)) return section.getBoolean(key);
        problem(key, "'" + section.get(key) + "' is not true or false, using " + fallback);
        return fallback;
    }

    @SafeVarargs
    final <E extends Enum<E>> E choice(String key, E fallback, E... options) {
        if (!has(key)) return fallback;
        String value = String.valueOf(section.get(key)).trim();
        StringJoiner names = new StringJoiner(", ");
        for (E option : options) {
            if (option.name().equalsIgnoreCase(value)) return option;
            names.add(name(option));
        }
        problem(key, "'" + value + "' is not one of " + names + ", using " + name(fallback));
        return fallback;
    }

    String text(String key, String fallback) {
        return has(key) ? String.valueOf(section.get(key)).trim() : fallback;
    }

    List<String> texts(String key) {
        return section.getStringList(key);
    }

    Set<NamespacedKey> biomes(String key, Set<NamespacedKey> fallback) {
        if (!has(key)) return fallback;
        Registry<Biome> known = RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME); // with those from data packs
        Set<NamespacedKey> keys = new HashSet<>();
        for (String name : texts(key)) {
            NamespacedKey biome = NamespacedKey.fromString(name.trim().toLowerCase(Locale.ROOT));
            if (biome == null || known.get(biome) == null) problem(key, "there is no biome '" + name + "', skipping it");
            else keys.add(biome);
        }
        return Set.copyOf(keys);
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** 50 instead of 50.0. */
    private static String text(double number) {
        return number == Math.rint(number) && Math.abs(number) < 1e15 ? String.valueOf((long) number) : String.valueOf(number);
    }
}
