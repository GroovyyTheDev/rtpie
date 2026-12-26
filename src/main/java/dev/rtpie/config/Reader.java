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
        return section.isSet(path(key));
    }

    boolean hasSection(String key) {
        return section.isConfigurationSection(path(key));
    }

    private @Nullable Object value(String key) {
        return section.get(path(key));
    }

    /** config.yml is read with another separator than a dot, because the name of a world can have one. */
    private String path(String key) {
        return key.replace('.', separator());
    }

    private char separator() {
        return section.getRoot() == null ? '.' : section.getRoot().options().pathSeparator();
    }

    void problem(String key, String what) {
        String path = section.getCurrentPath() == null ? "" : section.getCurrentPath().replace(separator(), '.');
        problems.add((path.isEmpty() ? key : path + "." + key) + ": " + what);
    }

    /** Reports settings that do not exist, which is what a typo looks like. */
    void onlyKnows(Collection<String> keys) {
        for (String key : section.getKeys(false)) {
            if (!keys.contains(key)) problem(key, "there is no such setting, it does nothing");
        }
    }

    /** The same for the settings below a key. */
    void onlyKnows(String key, String... keys) {
        ConfigurationSection below = section.getConfigurationSection(path(key));
        if (below != null) new Reader(below, problems).onlyKnows(List.of(keys));
        else if (has(key)) problem(key, "'" + value(key) + "' does nothing here, the settings go on lines of their own below it");
    }

    double number(String key, double fallback, double min, double max) {
        if (!has(key)) return fallback;
        Object value = value(key);
        double number;
        try {
            number = value instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            problem(key, "'" + value + "' is not a number, using " + format(fallback));
            return fallback;
        }
        if (number >= min && number <= max) return number;
        double nearest = number > max ? max : min;
        problem(key, format(number) + " is not between " + format(min) + " and " + format(max) + ", using " + format(nearest));
        return nearest;
    }

    int whole(String key, int fallback, int min, int max) {
        return (int) number(key, fallback, min, max);
    }

    @Nullable Integer wholeOrAuto(String key, @Nullable Integer fallback) {
        if (!has(key)) return fallback;
        if ("auto".equalsIgnoreCase(String.valueOf(value(key)).trim())) return null;
        return whole(key, 0, -4096, 4096);
    }

    boolean flag(String key, boolean fallback) {
        if (!has(key)) return fallback;
        if (value(key) instanceof Boolean flag) return flag;
        problem(key, "'" + value(key) + "' is not true or false, using " + fallback);
        return fallback;
    }

    @SafeVarargs
    final <E extends Enum<E>> E choice(String key, E fallback, E... options) {
        if (!has(key)) return fallback;
        String value = String.valueOf(value(key)).trim();
        StringJoiner names = new StringJoiner(", ");
        for (E option : options) {
            if (option.name().equalsIgnoreCase(value)) return option;
            names.add(name(option));
        }
        problem(key, "'" + value + "' is not one of " + names + ", using " + name(fallback));
        return fallback;
    }

    String text(String key, String fallback) {
        return has(key) ? String.valueOf(value(key)).trim() : fallback;
    }

    /** A single value is a list of one. */
    List<String> texts(String key) {
        if (!has(key) || value(key) instanceof List<?>) return section.getStringList(path(key));
        if (!hasSection(key)) return List.of(text(key, ""));
        problem(key, "this has to be a list");
        return List.of();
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
        if (keys.isEmpty() && !texts(key).isEmpty()) problem(key, "there is no biome left in the list, so it does nothing");
        return Set.copyOf(keys);
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** 50 instead of 50.0. */
    private static String format(double number) {
        return number == Math.rint(number) && Math.abs(number) < 1e15 ? String.valueOf((long) number) : String.valueOf(number);
    }
}
