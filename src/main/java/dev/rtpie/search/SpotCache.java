package dev.rtpie.search;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.config.Config;
import dev.rtpie.config.SearchRules;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.stream.Stream;

/**
 * Keeps a few spots ready for every area in use, so a teleport does not have to wait for a search. They are found in the
 * background, a restart keeps them in spots.txt, and they are looked at again right before they are used.
 */
public final class SpotCache {

    private static final int MAX_AREAS = 32;
    private static final int MAX_SEARCHES = 2;
    private static final long REFILL_TICKS = 5;
    /** With more players online than ready-spots, there is a spot for each of them, up to this many. */
    private static final int MAX_FOR_PLAYERS = 50;

    /** What makes spots interchangeable: the world and the search rules, compared by value. */
    private record Key(UUID world, SearchRules rules) {
    }

    private static final class Ready {
        final World world;
        final SearchRules rules;
        /** Spots with the land around them. */
        final Queue<Land> spots = new ConcurrentLinkedQueue<>();
        /** Land that someone is on the way to. When there are no other spots, players share it. */
        final Queue<Land> taken = new ConcurrentLinkedQueue<>();
        /** Safe spots where the land around them is still missing. They are only used when there are no others. */
        final Queue<Location> bare = new ConcurrentLinkedQueue<>();
        volatile boolean searching = false;
        volatile boolean addingLand = false;
        /** Players come here. Areas that nobody goes to do not need a spot for every player. */
        volatile boolean used = false;
        /** Rounds to wait after searches that found nothing, so an impossible area does not generate chunks for ever. */
        volatile int pause = 0;
        volatile int failures = 0;

        Ready(World world, SearchRules rules) {
            this.world = world;
            this.rules = rules;
        }

        int size() {
            return spots.size() + bare.size();
        }

        List<Location> all() {
            return Stream.concat(spots.stream().map(Land::spot), bare.stream()).toList();
        }

        /** The same text as long as the spots would be the same ones. */
        String name() {
            return world.getUID() + " " + rules.describe() + " " + Area.of(world, rules, null);
        }
    }

    private final RTPiePlugin plugin;
    private final SpotFinder finder;
    private final Path file;
    private final Map<Key, Ready> areas = new ConcurrentHashMap<>();
    private final AtomicInteger searches = new AtomicInteger();
    /** Spots from before a reload or restart, by the name of their area. */
    private final Map<String, List<Location>> kept = new ConcurrentHashMap<>();
    private @Nullable ScheduledTask task;

    public SpotCache(RTPiePlugin plugin, SpotFinder finder, Path file) {
        this.plugin = plugin;
        this.finder = finder;
        this.file = file;
    }

    /** Starts over with the current config. Areas that are still the same keep their spots. */
    public void restart() {
        stop();
        if (plugin.config().readySpots == 0) return;
        Bukkit.getWorlds().forEach(this::watch);
        task = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, run -> refill(), 100, REFILL_TICKS);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
        if (!areas.isEmpty()) kept.clear(); // at the start it has the spots of the last run
        for (Ready ready : areas.values()) {
            if (ready.size() > 0) kept.put(ready.name(), ready.all());
        }
        areas.clear();
    }

    /** Keeps spots ready for everyone who uses the normal rules of a world. */
    public void watch(World world) {
        Config config = plugin.config();
        if (config.isEnabled(world) && config.destination(world.getName()).equalsIgnoreCase(world.getName())) {
            area(world, config.rules(world.getName(), null).search());
        }
    }

    public void forget(World world) {
        areas.keySet().removeIf(key -> key.world.equals(world.getUID()));
    }

    /** How many spots are kept ready for this area at the moment. */
    public int target(World world, SearchRules rules) {
        Ready ready = areas.get(new Key(world.getUID(), rules));
        return ready == null ? 0 : target(ready);
    }

    private int target(Ready ready) {
        int least = plugin.config().readySpots;
        return ready.used ? Math.max(least, Math.min(MAX_FOR_PLAYERS, Bukkit.getOnlinePlayers().size())) : least;
    }

    /** A ready spot if there is one, or else a new search. */
    public CompletableFuture<SpotFinder.Result> take(World world, SearchRules rules, Location player) {
        Ready ready = area(world, rules);
        if (ready != null) ready.used = true;
        SpotFinder.Result next = ready == null ? null : next(ready);
        if (next == null) return finder.find(world, rules, player, true);
        if (next.land() != null) finder.loadFirst(next.spot());
        return finder.isStillSafe(next.spot()).thenCompose(safe -> safe ? CompletableFuture.completedFuture(next) : take(world, rules, player));
    }

    /** Everyone gets a place of their own while there are any. After that, seeing the land counts more. */
    private static @Nullable SpotFinder.Result next(Ready ready) {
        Land land = ready.spots.poll();
        if (land != null) {
            land.take(System.nanoTime());
            ready.taken.add(land);
            return new SpotFinder.Result(land.spot(), 1, Map.of(), land);
        }
        while ((land = ready.taken.poll()) != null) {
            Location other = land.share();
            if (other == null) continue;
            ready.taken.add(land); // at the end, so players spread over all of them
            return new SpotFinder.Result(other, 1, Map.of(), land);
        }
        Location bare = ready.bare.poll();
        return bare == null ? null : new SpotFinder.Result(bare, 1, Map.of(), null);
    }

    /** For a spot that was taken but not used. */
    public void giveBack(World world, SearchRules rules, SpotFinder.Result result) {
        Ready ready = areas.get(new Key(world.getUID(), rules));
        if (ready == null || result.spot() == null) return;
        Land land = result.land();
        if (land == null) ready.bare.add(result.spot());
        else if (land.giveBack(result.spot())) ready.spots.add(land);
    }

    /** Whether spots for these rules can be kept, or have to be searched for each time. */
    public boolean keeps(World world, SearchRules rules) {
        return areas.containsKey(new Key(world.getUID(), rules));
    }

    public int size(World world, SearchRules rules) {
        Ready ready = areas.get(new Key(world.getUID(), rules));
        return ready == null ? 0 : ready.size();
    }

    private @Nullable Ready area(World world, SearchRules rules) {
        if (rules.followsPlayer() || plugin.config().readySpots == 0) return null;
        Key key = new Key(world.getUID(), rules);
        Ready ready = areas.get(key);
        if (ready != null || areas.size() >= MAX_AREAS) return ready;
        return areas.computeIfAbsent(key, k -> {
            Ready created = new Ready(world, rules);
            List<Location> before = kept.remove(created.name());
            if (before != null) before.forEach(spot -> created.bare.add(new Location(world, spot.getX(), spot.getY(), spot.getZ())));
            created.used = world.equals(Bukkit.getWorlds().getFirst()) || created.size() > plugin.config().readySpots;
            return created;
        });
    }

    private void refill() {
        for (Ready ready : areas.values()) {
            ready.taken.removeIf(land -> !land.isShareable());
            if (ready.searching) continue;
            // the land around the first ones goes before more spots, because a whole group can use it
            boolean landFirst = ready.spots.size() < plugin.config().readySpots && ready.size() >= plugin.config().readySpots;
            if (landFirst || ready.size() >= target(ready)) {
                addLand(ready);
                continue;
            }
            if (ready.pause > 0) {
                ready.pause--;
                continue;
            }
            if (searches.get() >= MAX_SEARCHES) continue;
            searches.incrementAndGet();
            ready.searching = true;
            finder.find(ready.world, ready.rules, null, false).whenComplete((result, error) -> {
                if (error == null && result.spot() != null) {
                    ready.bare.add(result.spot());
                    ready.failures = 0;
                } else {
                    failed(ready, result, error);
                }
                ready.searching = false;
                searches.decrementAndGet();
            });
        }
    }

    private void addLand(Ready ready) {
        Location spot = ready.bare.peek();
        if (spot == null || ready.addingLand || searches.get() >= MAX_SEARCHES) return;
        searches.incrementAndGet();
        ready.addingLand = true;
        finder.generateAround(spot, ready.rules).whenComplete((land, error) -> {
            if (error == null && ready.bare.remove(spot)) ready.spots.add(land); // or else someone is on the way there
            ready.addingLand = false;
            searches.decrementAndGet();
        });
    }

    private void failed(Ready ready, @Nullable SpotFinder.Result result, @Nullable Throwable error) {
        int failures = ++ready.failures;
        ready.pause = 8 << Math.min(6, failures); // 4 seconds at first, 2 minutes in the end
        if (error instanceof TimeoutException) {
            plugin.getLogger().warning("A search in " + ready.world.getName() + " took too long. The server is busy generating chunks, so it goes on later.");
        } else if (error != null) {
            plugin.getLogger().log(Level.WARNING, "A search in " + ready.world.getName() + " failed", error);
        } else if (failures == 3) {
            plugin.getLogger().warning("No safe spot in " + ready.world.getName() + " after 3 searches, trying less often from now on. "
                    + "Places were turned down because: " + RTPiePlugin.describe(result) + ". See /rtpie info " + ready.world.getName() + ".");
        }
    }

    /** Reads the spots of the last run. The file is gone afterwards, so a crash cannot bring back spots that were used. */
    public void load() {
        if (!Files.exists(file)) return;
        try {
            for (String line : Files.readAllLines(file)) {
                String[] parts = line.split("\t");
                try {
                    Location spot = new Location(null, Double.parseDouble(parts[1]), Double.parseDouble(parts[2]), Double.parseDouble(parts[3]));
                    kept.computeIfAbsent(parts[0], name -> new ArrayList<>()).add(spot);
                } catch (NumberFormatException | IndexOutOfBoundsException e) {
                    plugin.getLogger().warning("spots.txt: skipping a line that is damaged");
                }
            }
            Files.delete(file);
        } catch (IOException e) {
            kept.clear(); // they can always be searched for again
            plugin.getLogger().log(Level.WARNING, "spots.txt could not be read", e);
        }
    }

    public void save() {
        List<String> lines = new ArrayList<>();
        for (Ready ready : areas.values()) {
            String name = ready.name();
            for (Location spot : ready.all()) lines.add(name + "\t" + spot.getX() + "\t" + spot.getY() + "\t" + spot.getZ());
        }
        if (lines.isEmpty()) return;
        try {
            Files.write(file, lines);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "spots.txt could not be saved", e);
        }
    }
}
