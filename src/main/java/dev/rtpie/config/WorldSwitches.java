package dev.rtpie.config;

import dev.rtpie.TextFile;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Worlds that were turned on or off with a command or in the menu. Kept in worlds.txt, one line each: "off on world_the_end"
 * is off now, and was on in config.yml at that time. Once config.yml says something else, that is newer and counts.
 */
public final class WorldSwitches {

    private record Turned(boolean on, boolean inConfig) {
    }

    private final Path file;
    private final Logger logger;
    private final Map<String, Turned> turned = new ConcurrentSkipListMap<>(String.CASE_INSENSITIVE_ORDER);

    public WorldSwitches(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    /** @return false if the file is there but cannot be read, so nobody knows which worlds are off */
    public boolean load() {
        if (!Files.exists(file)) return true;
        try {
            for (String line : new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines().toList()) {
                String[] parts = line.split(" ", 3);
                if (parts.length == 3) turned.put(parts[2], new Turned(parts[0].equals("on"), parts[1].equals("on")));
                else if (!line.isBlank()) logger.warning("worlds.txt: skipping a line that is damaged: " + line);
            }
            return true;
        } catch (IOException e) {
            logger.log(Level.SEVERE, "worlds.txt cannot be read", e);
            return false;
        }
    }

    public boolean isOn(World world, Config config) {
        Turned switched = current(world, config);
        return switched == null ? config.isEnabled(world) : switched.on;
    }

    /** Off because of a command, and not because of config.yml. */
    public boolean isTurnedOff(World world, Config config) {
        Turned switched = current(world, config);
        return switched != null && !switched.on;
    }

    private @Nullable Turned current(World world, Config config) {
        Turned switched = turned.get(world.getName());
        return switched == null || switched.inConfig != config.isEnabled(world) ? null : switched;
    }

    /** @return false if it could not be saved and only counts until the server stops */
    public synchronized boolean turn(World world, Config config, boolean on) {
        turned.put(world.getName(), new Turned(on, config.isEnabled(world)));
        return save();
    }

    /** Drops what is older than a change in config.yml, or it would count again when that is changed back. */
    public synchronized void clean(List<World> worlds, Config config) {
        boolean changed = false;
        for (World world : worlds) {
            if (current(world, config) == null && turned.remove(world.getName()) != null) changed = true;
        }
        if (changed) save();
    }

    private boolean save() {
        List<String> lines = new ArrayList<>();
        turned.forEach((world, switched) -> lines.add((switched.on ? "on " : "off ") + (switched.inConfig ? "on " : "off ") + world));
        try {
            TextFile.write(file, lines);
            return true;
        } catch (IOException e) {
            logger.log(Level.WARNING, "worlds.txt could not be saved", e);
            return false;
        }
    }
}
