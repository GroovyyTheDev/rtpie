package dev.rtpie.menu;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import org.bukkit.Registry;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Something a click does, written as {@code [player] spawn}. */
record Action(Type type, String value) {

    enum Type {
        PLAYER(true), CONSOLE(true), MESSAGE(true), BROADCAST(true), SOUND(true),
        /** Opens another menu. */
        MENU(true),
        CLOSE(false),
        /** A random teleport, to the world and biome of the item if it has any. */
        RTP(false),
        /** Turns the random teleports in the world of the item on or off, for admins. */
        TOGGLE(false),
        NEXT(false), PREVIOUS(false);

        private final boolean needsValue;

        Type(boolean needsValue) {
            this.needsValue = needsValue;
        }
    }

    private static final Pattern WRITTEN = Pattern.compile("\\[(\\w+)]\\s*(.*)");

    static List<Action> read(@Nullable Object written, String where, List<String> problems) {
        List<Action> actions = new ArrayList<>();
        List<?> lines = written instanceof List<?> list ? list : written == null ? List.of() : List.of(written);
        for (Object line : lines) {
            Matcher matcher = WRITTEN.matcher(String.valueOf(line).trim());
            Type type = matcher.matches() ? type(matcher.group(1)) : null;
            if (type == null) {
                problems.add(where + ": '" + line + "' has to start with one of " + Arrays.stream(Type.values())
                        .map(one -> "[" + one.name().toLowerCase(Locale.ROOT) + "]").collect(Collectors.joining(" ")));
            } else if (type.needsValue && matcher.group(2).isBlank()) {
                problems.add(where + ": there is nothing after " + line);
            } else if (type == Type.SOUND && sound(matcher.group(2)) == null) {
                problems.add(where + ": '" + line + "' is not a sound, use something like [sound] ui.button.click 0.5 1");
            } else {
                String value = matcher.group(2);
                boolean command = type == Type.PLAYER || type == Type.CONSOLE;
                actions.add(new Action(type, command && value.startsWith("/") ? value.substring(1) : value));
            }
        }
        return actions;
    }

    private static @Nullable Type type(String name) {
        return Arrays.stream(Type.values()).filter(type -> type.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    /** {@code ui.button.click 0.5 1} or {@code UI_BUTTON_CLICK 0.5 1}: a sound, and how loud and how high it is. */
    static @Nullable Sound sound(String written) {
        String[] parts = written.trim().split("\\s+");
        String name = parts[0].toLowerCase(Locale.ROOT);
        Key key = Key.parseable(name) ? Key.key(name) : null;
        if (name.indexOf('.') < 0) {
            key = Registry.SOUNDS.stream().map(Registry.SOUNDS::getKey)
                    .filter(one -> one != null && one.getKey().replace('.', '_').equals(name)).findFirst().orElse(null);
        }
        if (key == null) return null;
        try {
            return Sound.sound(key, Sound.Source.MASTER, parts.length > 1 ? Float.parseFloat(parts[1]) : 1,
                    parts.length > 2 ? Float.parseFloat(parts[2]) : 1);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
