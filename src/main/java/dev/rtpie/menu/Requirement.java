package dev.rtpie.menu;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * Something that has to be true to see or click an item: a permission, or a comparison of two texts or numbers.
 *
 * @param input the permission, or what is compared
 */
record Requirement(String type, boolean not, String input, String output) {

    private static final Set<String> TYPES = Set.of("has permission", "string equals", "string equals ignorecase",
            "string contains", "==", "!=", ">", ">=", "<", "<=");

    /** Several of them, and what happens if one is not met. */
    record All(List<Requirement> requirements, List<Action> otherwise) {

        static final All NONE = new All(List.of(), List.of());

        boolean met(Player player, UnaryOperator<String> values) {
            for (Requirement requirement : requirements) {
                if (!requirement.met(player, values)) return false;
            }
            return true;
        }

        static All read(@Nullable Object written, String where, List<String> problems) {
            if (written == null) return NONE;
            ConfigurationSection list = written instanceof ConfigurationSection section ? section.getConfigurationSection("requirements") : null;
            if (list == null) {
                problems.add(where + ": there are no 'requirements' in it");
                return NONE;
            }
            List<Requirement> all = new ArrayList<>();
            for (String name : list.getKeys(false)) {
                ConfigurationSection one = list.getConfigurationSection(name);
                String type = one == null ? "" : one.getString("type", "").toLowerCase(Locale.ROOT).trim();
                boolean not = type.startsWith("!") && !type.equals("!=");
                if (not) type = type.substring(1).trim();
                if (!TYPES.contains(type)) {
                    problems.add(where + "." + name + ": there is no type '" + type + "', use one of " + String.join(", ", TYPES.stream().sorted().toList()));
                    // showing something that should be hidden would be worse
                    type = "never";
                }
                all.add(new Requirement(type, not, one == null ? "" : one.getString(type.equals("has permission") ? "permission" : "input", ""),
                        one == null ? "" : one.getString("output", "")));
            }
            return new All(all, Action.read(((ConfigurationSection) written).get("deny_commands"), where + ".deny_commands", problems));
        }
    }

    private boolean met(Player player, UnaryOperator<String> values) {
        if (type.equals("never")) return false;
        String a = values.apply(input);
        String b = values.apply(output);
        return not != switch (type) {
            case "has permission" -> player.hasPermission(a);
            case "string equals" -> a.equals(b);
            case "string equals ignorecase" -> a.equalsIgnoreCase(b);
            case "string contains" -> a.contains(b);
            default -> compare(number(a), number(b));
        };
    }

    private boolean compare(double a, double b) {
        return switch (type) {
            case "==" -> a == b;
            case "!=" -> a != b;
            case ">" -> a > b;
            case ">=" -> a >= b;
            case "<" -> a < b;
            default -> a <= b;
        };
    }

    /** Not a number is not equal to, above or below anything. */
    private static double number(String text) {
        try {
            return Double.parseDouble(text.replace(",", "").trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
