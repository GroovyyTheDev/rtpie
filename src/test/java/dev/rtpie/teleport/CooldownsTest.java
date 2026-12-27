package dev.rtpie.teleport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CooldownsTest {

    private static final int DAY = 24 * 60 * 60;

    @TempDir
    Path dir;
    private final UUID player = UUID.randomUUID();

    private Path file() {
        return dir.resolve("cooldowns.txt");
    }

    private Cooldowns cooldowns() {
        Cooldowns cooldowns = new Cooldowns(file(), Logger.getLogger("test"));
        cooldowns.load();
        return cooldowns;
    }

    @Test
    void aCooldownCountsDown() {
        Cooldowns cooldowns = cooldowns();
        assertEquals(0, cooldowns.remaining(player, null, 60));
        cooldowns.start(player, "world");
        long now = System.currentTimeMillis();
        long left = cooldowns.remaining(player, null, 60, now);
        assertTrue(left > 59_000 && left <= 60_000, "left " + left);
        assertEquals(0, cooldowns.remaining(player, null, 60, now + 60_001));
        cooldowns.reset(player);
        assertEquals(0, cooldowns.remaining(player, null, 60, now));
    }

    @Test
    void cooldownsSurviveARestart() {
        Cooldowns before = cooldowns();
        before.start(player, "world");
        before.save(30 * DAY);
        assertTrue(cooldowns().remaining(player, null, 30 * DAY) > 29L * DAY * 1000);
        assertFalse(Files.exists(dir.resolve("cooldowns.txt.tmp")));
    }

    @Test
    void everyWorldIsKeptToo() {
        Cooldowns before = cooldowns();
        before.start(player, "my world=1");
        before.save(DAY);
        Cooldowns after = cooldowns();
        assertTrue(after.remaining(player, "my world=1", 60) > 0);
        assertTrue(after.remaining(player, null, 60) > 0);
        assertEquals(0, after.remaining(player, "other", 60));
        after.reset(player);
        assertEquals(0, after.remaining(player, "my world=1", 60) + after.remaining(player, null, 60));
    }

    @Test
    void aDamagedLineOnlyCostsThatLine() throws Exception {
        Files.writeString(file(), "garbage\n" + player + "=" + System.currentTimeMillis() + "\n" + UUID.randomUUID() + "=12x\n=\n");
        assertTrue(cooldowns().remaining(player, null, 60) > 0);
    }

    @Test
    void aByteThatIsNoTextOnlyCostsItsLine() throws Exception {
        Files.write(file(), new byte[] {'a', (byte) 0xff, '\n'});
        Files.writeString(file(), player + "=" + System.currentTimeMillis() + "\n", StandardOpenOption.APPEND);
        assertTrue(cooldowns().remaining(player, null, 60) > 0);
    }

    @Test
    void aClockThatWasAheadLocksNobodyOut() throws Exception {
        Files.writeString(file(), player + "=" + (System.currentTimeMillis() + 1000L * DAY * 1000) + "\n");
        Cooldowns cooldowns = cooldowns();
        assertTrue(cooldowns.remaining(player, null, 60) <= 60_000);
        assertEquals(0, cooldowns.remaining(player, null, 60, System.currentTimeMillis() + 61_000));
    }

    @Test
    void entriesThatCannotMatterAnyMoreAreDropped() throws Exception {
        Files.writeString(file(), player + "=" + (System.currentTimeMillis() - 120_000) + "\n");
        Cooldowns cooldowns = cooldowns();
        UUID recent = UUID.randomUUID();
        cooldowns.start(recent, "world");
        cooldowns.save(60);
        String saved = Files.readString(file());
        assertTrue(saved.contains(recent.toString()));
        assertFalse(saved.contains(player.toString()));
    }

    @Test
    void nothingIsWrittenWhenNothingChanged() {
        cooldowns().save(60);
        assertFalse(Files.exists(file()));
    }
}
