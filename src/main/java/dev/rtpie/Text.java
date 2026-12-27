package dev.rtpie;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Reads every way of writing colours: MiniMessage, codes such as {@code &a}, {@code &#ff7aa8}, {@code {#ff7aa8}},
 * {@code &x&f&f&7&a&a&8} and {@code #ff7aa8Hello}, and the colour names of HTML as tags, such as {@code <hotpink>}.
 */
public final class Text {

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    /** A bare #ff7aa8 is only a colour if a text starts right behind it, so it can also be written about. */
    private static final Pattern CODE = Pattern.compile("[&§]x((?:[&§][0-9a-f]){6})|[&§{]#([0-9a-f]{6})}?"
            + "|(?<![<:#/'\"\\\\])#([0-9a-f]{6})(?=[^\\s<.,;:)])|[&§]([0-9a-fk-or])", Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME = Pattern.compile("(?<=[<:/])[a-z]+(?=[:>])");
    private static final Map<Character, String> LOOKS = Map.of('k', "obfuscated", 'l', "bold", 'm', "strikethrough",
            'n', "underlined", 'o', "italic");
    /** Every {@code <} that is not the start of a tag for how text looks. */
    private static final Pattern OTHER_TAG = Pattern.compile("<(?!/?!?(?:#[0-9a-f]{6}|" + String.join("|", NamedTextColor.NAMES.keys())
            + "|grey|dark_grey|color|colour|c|gradient|rainbow|shadow|bold|b|italic|em|i|underlined|u|strikethrough|st|obfuscated|obf|reset"
            + ")[:>])", Pattern.CASE_INSENSITIVE);

    private Text() {
    }

    public static Component parse(String text, TagResolver... tags) {
        return MINI.deserialize(toMiniMessage(text), tags);
    }

    /** Turns all the other ways of writing colours into MiniMessage tags. */
    public static String toMiniMessage(String text) {
        String result = text;
        if (text.indexOf('<') >= 0) {
            result = NAME.matcher(text).replaceAll(match -> {
                TextColor color = HtmlColors.get(match.group());
                return color == null ? match.group() : color.asHexString();
            });
        }
        if (result.indexOf('&') < 0 && result.indexOf('§') < 0 && result.indexOf('#') < 0) return result;

        // as in the game, a colour ends the bold and italic codes before it
        Deque<String> open = new ArrayDeque<>();
        return CODE.matcher(result).replaceAll(match -> {
            String hex = match.group(1) != null ? match.group(1).replaceAll("[&§]", "")
                    : match.group(2) != null ? match.group(2) : match.group(3);
            char code = match.group(4) == null ? '#' : Character.toLowerCase(match.group(4).charAt(0));
            String look = LOOKS.get(code);
            if (look != null) {
                open.push(look);
                return "<" + look + ">";
            }
            if (code == 'r') {
                open.clear();
                return "<reset>";
            }
            String ends = open.stream().map(one -> "</" + one + ">").collect(Collectors.joining());
            open.clear();
            return Matcher.quoteReplacement(ends + "<" + (hex == null ? named(code) : "#" + hex.toLowerCase(Locale.ROOT)) + ">");
        }).replace("§", ""); // MiniMessage refuses a text that still has one
    }

    private static NamedTextColor named(char code) {
        return switch (code) {
            case '0' -> NamedTextColor.BLACK;
            case '1' -> NamedTextColor.DARK_BLUE;
            case '2' -> NamedTextColor.DARK_GREEN;
            case '3' -> NamedTextColor.DARK_AQUA;
            case '4' -> NamedTextColor.DARK_RED;
            case '5' -> NamedTextColor.DARK_PURPLE;
            case '6' -> NamedTextColor.GOLD;
            case '7' -> NamedTextColor.GRAY;
            case '8' -> NamedTextColor.DARK_GRAY;
            case '9' -> NamedTextColor.BLUE;
            case 'a' -> NamedTextColor.GREEN;
            case 'b' -> NamedTextColor.AQUA;
            case 'c' -> NamedTextColor.RED;
            case 'd' -> NamedTextColor.LIGHT_PURPLE;
            case 'e' -> NamedTextColor.YELLOW;
            default -> NamedTextColor.WHITE;
        };
    }

    /** A value of another plugin, which can have a text of a player in it: it keeps its looks, but nothing that clicks. */
    public static String looksOnly(String value) {
        return OTHER_TAG.matcher(value.replace("\\", "")).replaceAll("\\\\<");
    }
}
