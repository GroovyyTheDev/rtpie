package dev.rtpie.menu;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.event.inventory.ClickType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * How an item looks and what a click on it does, as it is written in the file.
 *
 * @param material null for one that fits the place
 * @param clicks   what each kind of click does. The ones for every click are in all of them
 */
record MenuItem(@Nullable String material, int amount, @Nullable Integer modelData, @Nullable NamespacedKey model,
                @Nullable String name, List<String> lore, boolean glow, Requirement.All view, Requirement.All click,
                Map<ClickType, List<Action>> clicks) {

    private static final Map<ClickType, String> CLICKS = new EnumMap<>(Map.of(
            ClickType.LEFT, "left_click_commands", ClickType.RIGHT, "right_click_commands",
            ClickType.SHIFT_LEFT, "shift_left_click_commands", ClickType.SHIFT_RIGHT, "shift_right_click_commands",
            ClickType.MIDDLE, "middle_click_commands"));
    static final Set<String> KEYS = Set.of("material", "amount", "model_data", "item_model", "display_name", "lore", "glow",
            "view_requirement", "click_requirement", "click_commands", "left_click_commands", "right_click_commands",
            "shift_left_click_commands", "shift_right_click_commands", "middle_click_commands");

    static MenuItem read(Map<String, Object> written, String where, List<String> problems) {
        String material = text(written.get("material"));
        if (material != null && !isHead(material) && material.indexOf('%') < 0) {
            Material found = Material.matchMaterial(material);
            if (found == null || !found.isItem() || found.isAir()) {
                problems.add(where + ": there is no item called '" + material + "'");
                material = "stone";
            }
        }
        Map<ClickType, List<Action>> clicks = new EnumMap<>(ClickType.class);
        List<Action> every = Action.read(written.get("click_commands"), where + ".click_commands", problems);
        CLICKS.forEach((type, key) -> {
            List<Action> all = new ArrayList<>(every);
            all.addAll(Action.read(written.get(key), where + "." + key, problems));
            clicks.put(type, all);
        });
        Object lore = written.get("lore");
        String model = text(written.get("item_model"));
        NamespacedKey modelKey = model == null ? null : NamespacedKey.fromString(model);
        if (model != null && modelKey == null) problems.add(where + ": '" + model + "' is not an item model, use something like pack:rose");
        Integer amount = number(written, "amount", where, problems);
        return new MenuItem(material, amount == null ? 1 : Math.clamp(amount, 1, 64), number(written, "model_data", where, problems),
                modelKey, text(written.get("display_name")),
                lore instanceof List<?> lines ? lines.stream().map(String::valueOf).toList() : lore == null ? List.of() : List.of(String.valueOf(lore)),
                Boolean.parseBoolean(text(written.get("glow"))),
                Requirement.All.read(written.get("view_requirement"), where + ".view_requirement", problems),
                Requirement.All.read(written.get("click_requirement"), where + ".click_requirement", problems), clicks);
    }

    static boolean isHead(String material) {
        return material.startsWith("head-") || material.startsWith("basehead-");
    }

    private static @Nullable String text(@Nullable Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static @Nullable Integer number(Map<String, Object> written, String key, String where, List<String> problems) {
        Object value = written.get(key);
        if (value == null) return null;
        if (value instanceof Integer number) return number;
        problems.add(where + ": " + key + " has to be a number, not '" + value + "'");
        return null;
    }

    /** Whether it shows something that can change at any time: a value of another plugin, or the time left. */
    boolean isLive() {
        return Stream.concat(Stream.of(material, name).filter(Objects::nonNull), lore.stream())
                .anyMatch(text -> text.indexOf('%') >= 0 || text.contains("{time}"));
    }

    boolean does(Action.Type type) {
        return clicks.values().stream().flatMap(List::stream).anyMatch(action -> action.type() == type);
    }
}
