package dev.rtpie.teleport;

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
 * When each player last teleported. Kept in cooldowns.txt, one "player=time" line each, so a restart does not reset
 * anyone's cooldown. A line that cannot be read costs that one player their cooldown and nothing else.
 */
public final class Cooldowns {

    private final Path file;
    private final Logger logger;
    private final Map<UUID, Long> lastUse = new ConcurrentHashMap<>();
    private volatile boolean changed = false;

    public Cooldowns(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    public void load() {
        if (!Files.exists(file)) return;
        try {
            for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().toList()) {
                int split = line.indexOf('=');
                try {
                    lastUse.put(UUID.fromString(line.substring(0, split)), Long.parseLong(line.substring(split + 1).trim()));
                } catch (IllegalArgumentException | IndexOutOfBoundsException e) {
                    logger.warning("cooldowns.txt: skipping a line that is damaged: " + line);
                }
            }
        } catch (IOException e) {
            logger.log(Level.WARNING, "cooldowns.txt could not be read, everyone starts without a cooldown", e);
        }
    }

    /** Milliseconds until the player can teleport again, 0 if they can now. */
    public long remaining(UUID player, int cooldownSeconds) {
        return remaining(player, cooldownSeconds, System.currentTimeMillis());
    }

    long remaining(UUID player, int cooldownSeconds, long now) {
        Long last = lastUse.get(player);
        if (last != null && last > now) { // the clock of the server was ahead
            lastUse.replace(player, last, now);
            last = now;
        }
        return last == null ? 0 : Math.max(0, last + cooldownSeconds * 1000L - now);
    }

    public void start(UUID player) {
        lastUse.put(player, System.currentTimeMillis());
        changed = true;
    }

    public void reset(UUID player) {
        if (lastUse.remove(player) != null) changed = true;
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
        lastUse.forEach((player, last) -> lines.add(player + "=" + last));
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
