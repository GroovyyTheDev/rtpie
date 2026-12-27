package dev.rtpie;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TextTest {

    @Test
    void timeIsShort() {
        assertEquals("0s", TimeFormat.format(0));
        assertEquals("30s", TimeFormat.format(30_000));
        assertEquals("2s", TimeFormat.format(1_001)); // rounded up, so nobody is told to wait 0s
        assertEquals("1m 5s", TimeFormat.format(65_000));
        assertEquals("1h 1m", TimeFormat.format(3_660_000));
        assertEquals("1d 2h", TimeFormat.format(93_600_000));
    }

    @Test
    void oldColourCodesBecomeTags() {
        assertEquals("<#ff8800>Hi", Text.toMiniMessage("&#ff8800Hi"));
        assertEquals("<gray>a<red>b<bold>c<reset>", Text.toMiniMessage("&7a&cb&lc&r"));
        assertEquals("Salt&Pepper", Text.toMiniMessage("Salt&Pepper"));
    }

    private static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }

    @Test
    void everyWayToWriteAColor() {
        Component pink = Component.text("Hi", TextColor.color(0xff69b4));
        for (String text : new String[]{"<#ff69b4>Hi", "<hotpink>Hi", "<color:hotpink>Hi", "&#ff69b4Hi", "§#FF69B4Hi", "{#ff69b4}Hi",
                "#ff69b4Hi", "&x&f&f&6&9&b&4Hi", "§x§f§f§6§9§b§4Hi"}) {
            assertEquals(pink, Text.parse(text), text);
        }
        assertEquals(Component.text("Hi", NamedTextColor.RED), Text.parse("&cHi"));
        assertEquals(Component.text("Hi", NamedTextColor.GOLD), Text.parse("<gold>Hi")); // the one of Minecraft
        assertEquals("ab", plain(Text.parse("#ff7aa8a#ff7bb0b")));
    }

    @Test
    void aColorEndsBoldAsInTheGame() {
        assertEquals(Text.parse("<bold>a</bold><red>b"), Text.parse("&la&cb"));
        assertEquals(TextDecoration.State.TRUE, Text.parse("&c&lb").decoration(TextDecoration.BOLD));
        assertEquals(Text.parse("<bold>a<reset>b"), Text.parse("&la&rb"));
    }

    @Test
    void ordinaryTextStays() {
        for (String text : new String[]{"Use #ff7aa8 #7cc7ff", "#ff7aa8.", "Tom & Jerry", "5 < 6", "#1 in chat", "a {name} b"}) {
            assertEquals(Component.text(text), Text.parse(text));
        }
    }

    @Test
    void aValueOnlyKeepsItsLooks() {
        assertEquals("<red>Admin</red> <gradient:red:blue>x", Text.looksOnly("<red>Admin</red> <gradient:red:blue>x"));
        for (String bad : new String[]{"<click:run_command:'/op me'>x", "\\<click:run_command:'/op me'>x", "<<click:run_command:'/op me'>x",
                "<HOVER:show_text:a>x", "<insert:a>x", "<red><lang:a>x"}) {
            Component read = Text.parse(Text.looksOnly(bad));
            assertEquals(bad.replace("\\", "").replace("<red>", ""), plain(read));
        }
    }
}
