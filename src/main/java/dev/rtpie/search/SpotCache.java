package dev.rtpie.search;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.config.Config;
import dev.rtpie.config.SearchRules;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Level;

/**
 * Keeps a few spots ready for every area in use, so a teleport does not have to wait for a search. They are found one at
 * a time in the background, and looked at again right before they are used.
 */
public final class SpotCache {

    private static final int MAX_AREAS = 32;
    private static final long REFILL_TICKS = 5;
    /** With more players online than ready-spots, there is a spot for each of them, up to this many. */
    private static final int MAX_FOR_PLAYERS = 50;

    /** What makes spots interchangeable: the world and the search rules, compared by value. */
    private record Key(UUID world, SearchRules rules) {
    }

    private static final class Ready {
        final World world;
        final SearchRules rules;
        final Queue<Location> spots = new ConcurrentLinkedQueue<>();
        volatile boolean searching = false;
        /** Rounds to wait after searches that found nothing, so an impossible area does not generate chunks for ever. */
        volatile int pause = 0;
        volatile int failures = 0;

        Ready(World world, SearchRules rules) {
            this.world = world;
            this.rules = rules;
        }
    }

    private final RTPiePlugin plugin;
    private final SpotFinder finder;
    private final Map<Key, Ready> areas = new ConcurrentHashMap<>();
    private @Nullable ScheduledTask task;

    public SpotCache(RTPiePlugin plugin, SpotFinder finder) {
        this.plugin = plugin;
        this.finder = finder;
    }

    /** Starts over with the current config. */
    public void restart() {
        stop();
        if (plugin.config().readySpots == 0) return;
        Bukkit.getWorlds().forEach(this::watch);
        task = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, run -> refill(), 100, REFILL_TICKS);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
        areas.clear();
    }

    /** Keeps spots ready for everyone who uses the normal rules of a world. */
    public void watch(World world) {
        Config config = plugin.config();
        if (config.isEnabled(world.getName()) && config.destination(world.getName()).equalsIgnoreCase(world.getName())) {
            area(world, config.rules(world.getName(), null).search());
        }
    }

    public void forget(World world) {
        areas.keySet().removeIf(key -> key.world.equals(world.getUID()));
    }

    /** How many spots are kept ready for every area at the moment. */
    public int target() {
        int least = plugin.config().readySpots;
        return least == 0 ? 0 : Math.max(least, Math.min(MAX_FOR_PLAYERS, Bukkit.getOnlinePlayers().size()));
    }

    /** A ready spot if there is one, or else a new search. */
    public CompletableFuture<SpotFinder.Result> take(World world, SearchRules rules, Location player) {
        Ready ready = area(world, rules);
        Location spot = ready == null ? null : ready.spots.poll();
        if (spot == null) return finder.find(world, rules, player, true);
        return finder.isStillSafe(spot).thenCompose(safe -> safe
                ? CompletableFuture.completedFuture(new SpotFinder.Result(spot, 1, Map.of()))
                : take(world, rules, player));
    }

    public int size(World world, SearchRules rules) {
        Ready ready = areas.get(new Key(world.getUID(), rules));
        return ready == null ? 0 : ready.spots.size();
    }

    private @Nullable Ready area(World world, SearchRules rules) {
        if (rules.followsPlayer() || plugin.config().readySpots == 0) return null;
        Key key = new Key(world.getUID(), rules);
        Ready ready = areas.get(key);
        if (ready != null || areas.size() >= MAX_AREAS) return ready;
        return areas.computeIfAbsent(key, k -> new Ready(world, rules));
    }

    private void refill() {
        int target = target();
        for (Ready ready : areas.values()) {
            if (ready.searching || ready.spots.size() >= target) continue;
            if (ready.pause > 0) {
                ready.pause--;
                continue;
            }
            ready.searching = true;
            finder.find(ready.world, ready.rules, null, false).whenComplete((result, error) -> {
                if (error == null && result.spot() != null) {
                    ready.spots.add(result.spot());
                    ready.failures = 0;
                } else {
                    failed(ready, result, error);
                }
                ready.searching = false;
            });
        }
    }

    private void failed(Ready ready, @Nullable SpotFinder.Result result, @Nullable Throwable error) {
        int failures = ++ready.failures;
        ready.pause = 8 << Math.min(6, failures); // 4 seconds at first, 2 minutes in the end
        if (error != null) {
            plugin.getLogger().log(Level.WARNING, "A search in " + ready.world.getName() + " broke", error);
        } else if (failures == 3) {
            plugin.getLogger().warning("No safe spot in " + ready.world.getName() + " after 3 searches, trying less often from now on. "
                    + "Places were turned down because: " + RTPiePlugin.describe(result) + ". See /rtpie info " + ready.world.getName() + ".");
        }
    }
}
