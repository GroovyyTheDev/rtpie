package dev.rtpie;

import com.google.gson.Gson;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Counts servers and players for the plugin's website, every 30 minutes. "stats: false" in config.yml turns it off. */
final class Stats {

    /** A file that says where to send, so the website can move without an update. While it is empty, nothing is sent. */
    private static final String ADDRESS = "https://raw.githubusercontent.com/GroovyyTheDev/rtpie/main/docs/stats-address.txt";
    private static final int MINUTES = 30;
    private static final int LOOK_AGAIN = 24 * 60 / MINUTES;
    private static final int TIMEOUT_MILLIS = 5000;

    private final Plugin plugin;
    private final BooleanSupplier enabled;
    private final Supplier<List<String>> uses;
    private final String server;
    private @Nullable String address;
    private int runs;

    /** @param uses which optional features are on, as short words like "mysql" */
    Stats(Plugin plugin, BooleanSupplier enabled, Supplier<List<String>> uses) {
        this.plugin = plugin;
        this.enabled = enabled;
        this.uses = uses;
        // the same for all plugins of a server, and says nothing about it
        String world = Bukkit.getWorlds().getFirst().getUID() + ":" + Bukkit.getPort();
        this.server = UUID.nameUUIDFromBytes(world.getBytes(StandardCharsets.UTF_8)).toString();
    }

    void start() {
        // not all servers that restart at midnight at once
        int first = 5 + ThreadLocalRandom.current().nextInt(MINUTES);
        Bukkit.getAsyncScheduler().runAtFixedRate(plugin, task -> run(), first, MINUTES, TimeUnit.MINUTES);
    }

    private void run() {
        if (!enabled.getAsBoolean() || isOffForAll()) return;
        try {
            if (runs++ % LOOK_AGAIN == 0) address = findAddress(ADDRESS);
            if (address != null) send(address, report());
        } catch (IOException | IllegalArgumentException exception) {
            // the owner can't do anything about it, and the next try is in half an hour
            runs = 0; // the website may have moved
            plugin.getSLF4JLogger().debug("Could not send the statistics", exception);
        }
    }

    /** Owners who turned bStats off for all plugins don't want this either. */
    private boolean isOffForAll() {
        File file = new File(plugin.getDataFolder().getParentFile(), "bStats/config.yml");
        return file.isFile() && !YamlConfiguration.loadConfiguration(file).getBoolean("enabled", true);
    }

    String report() {
        return new Gson().toJson(Map.of(
                "server", server,
                "plugin", plugin.getName(),
                "version", plugin.getPluginMeta().getVersion(),
                "minecraft", Bukkit.getMinecraftVersion(),
                "software", Bukkit.getName(),
                "java", Runtime.version().feature(),
                "players", Bukkit.getOnlinePlayers().size(),
                "uses", uses.get()));
    }

    static @Nullable String findAddress(String file) throws IOException {
        HttpURLConnection connection = open(file);
        try (var in = connection.getInputStream()) {
            String found = new String(in.readNBytes(200), StandardCharsets.UTF_8).strip();
            return found.startsWith("https://") ? found : null;
        }
    }

    static int send(String address, String report) throws IOException {
        HttpURLConnection connection = open(address);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setInstanceFollowRedirects(false);
        connection.setDoOutput(true);
        byte[] body = report.getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(body.length);
        try (var out = connection.getOutputStream()) {
            out.write(body);
        }
        int status = connection.getResponseCode();
        connection.disconnect();
        return status;
    }

    private static HttpURLConnection open(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(address).toURL().openConnection();
        connection.setConnectTimeout(TIMEOUT_MILLIS);
        connection.setReadTimeout(TIMEOUT_MILLIS);
        return connection;
    }
}
