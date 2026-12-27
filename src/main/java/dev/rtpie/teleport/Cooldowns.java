package dev.rtpie.teleport;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * When each player last teleported, to any world and to each of them. Kept in cooldowns.txt, one "player=time" or
 * "player world=time" line each, so a restart does not reset anyone's cooldown. A line that cannot be read costs that one
 * player their cooldown and nothing else.
 */
public final class Cooldowns {

    /** The world is empty for the last teleport to any of them. */
    private record Use(UUID player, String world) {

        static Use read(String text) {
            int space = text.indexOf(' ');
            return space < 0 ? new Use(UUID.fromString(text), "") : new Use(UUID.fromString(text.substring(0, space)), text.substring(space + 1));
        }

        @Override
        public String toString() {
            return world.isEmpty() ? player.toString() : player + " " + world;
        }
    }

    private final Path file;
    private final Logger logger;
    private final Map<Use, Long> lastUse = new ConcurrentHashMap<>();
    private volatile boolean changed = false;

    public Cooldowns(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    public void load() {
        if (!Files.exists(file)) return;
        try {
            for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().toList()) {
                int split = line.lastIndexOf('=');
                try {
                    lastUse.put(Use.read(line.substring(0, split)), Long.parseLong(line.substring(split + 1).trim()));
                } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                    logger.warning("cooldowns.txt: skipping a line that is damaged: " + line);
                }
            }
        } catch (IOException e) {
            logger.log(Level.WARNING, "cooldowns.txt could not be read, everyone starts without a cooldown", e);
        }
    }

    /**
     * Milliseconds until the player can teleport again, 0 if they can now.
     *
     * @param world only teleports to this world count, or all of them if it is null
     */
    public long remaining(UUID player, @Nullable String world, int cooldownSeconds) {
        return remaining(player, world, cooldownSeconds, System.currentTimeMillis());
    }

    long remaining(UUID player, @Nullable String world, int cooldownSeconds, long now) {
        Use use = new Use(player, world == null ? "" : world);
        Long last = lastUse.get(use);
        if (last != null && last > now) { // the clock of the server was ahead
            lastUse.replace(use, last, now);
            last = now;
        }
        return last == null ? 0 : Math.max(0, last + cooldownSeconds * 1000L - now);
    }

    /** Both are kept, so the owner can change whether each world has its own cooldown at any time. */
    public void start(UUID player, String world) {
        long now = System.currentTimeMillis();
        lastUse.put(new Use(player, ""), now);
        lastUse.put(new Use(player, world), now);
        changed = true;
    }

    public void reset(UUID player) {
        if (lastUse.keySet().removeIf(use -> use.player.equals(player))) changed = true;
    }

    /**
     * Writes the file if something changed.
     *
     * @param longestCooldown in seconds; older entries cannot matter any more and are dropped
     */
    public synchronized void save(int longestCooldown) {
        if (!changed) return;
        changed = false;
        long oldest = System.currentTimeMillis() - longestCooldown * 1000L;
        lastUse.values().removeIf(last -> last < oldest);
        List<String> lines = new ArrayList<>(lastUse.size());
        lastUse.forEach((use, last) -> lines.add(use + "=" + last));
        try {
            // into a second file first, so a crash halfway cannot damage the real one
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temporary, lines);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            changed = true; // try again next time
            logger.log(Level.WARNING, "cooldowns.txt could not be saved, trying again in a moment", e);
        }
    }
}
