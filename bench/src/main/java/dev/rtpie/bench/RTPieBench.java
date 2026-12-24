package dev.rtpie.bench;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.sun.management.OperatingSystemMXBean;
import com.sun.management.ThreadMXBean;
import dev.rtpie.RTPiePlugin;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Runs every workload once the server is up, one after the other, writes bench-results.json and stops the server.
 * What is counted: chunks generated, CPU time of the whole process and of the main thread, memory allocated by the
 * main thread, how long each search took, and how long the ticks were.
 */
public final class RTPieBench extends JavaPlugin implements Listener {

    private static final OperatingSystemMXBean PROCESS = (OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
    private static final ThreadMXBean THREADS = (ThreadMXBean) ManagementFactory.getThreadMXBean();

    private final List<String> results = new ArrayList<>();
    private final List<Double> ticks = new ArrayList<>();
    private long chunksGenerated;
    private long mainThread;
    private RTPiePlugin rtpie;
    private Sample idlePerSecond = new Sample(0, 0, 0, 0, 0);

    /** Counters at one moment, or the difference between two moments. */
    private record Sample(long wall, long process, long main, long allocated, long chunks) {
        Sample since(Sample start) {
            return new Sample(wall - start.wall, process - start.process, main - start.main, allocated - start.allocated, chunks - start.chunks);
        }
    }

    private Sample now() {
        return new Sample(System.nanoTime(), PROCESS.getProcessCpuTime(), THREADS.getThreadCpuTime(mainThread),
                THREADS.getThreadAllocatedBytes(mainThread), chunksGenerated);
    }

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskLater(this, this::begin, 100L);
    }

    @EventHandler
    public void onChunk(ChunkLoadEvent event) {
        if (event.isNewChunk()) chunksGenerated++;
    }

    @EventHandler
    public void onTick(ServerTickEndEvent event) {
        ticks.add(event.getTickDuration());
    }

    private void begin() {
        mainThread = Thread.currentThread().threadId();
        rtpie = getPlugin(RTPiePlugin.class);
        World overworld = Bukkit.getWorld("world");
        World nether = Bukkit.getWorld("world_nether");
        // the first searches warm the JVM up and are not reported
        searches("warm-up", overworld, 16, 8, warm ->
                idle(() ->
                        searches("overworld, one at a time", overworld, 16, 1, a ->
                                searches("overworld, 32 at once", overworld, 64, 32, b ->
                                        searches("nether caves, 8 at once", nether, 32, 8, c -> {
                                            placeholders();
                                            cooldownSave();
                                            finish();
                                        })))));
    }

    /** What the server costs when nothing happens, taken off the other numbers. */
    private void idle(Runnable then) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            Sample start = now();
            Bukkit.getScheduler().runTaskLater(this, () -> {
                Sample used = now().since(start);
                double seconds = used.wall / 1e9;
                idlePerSecond = new Sample(0, (long) (used.process / seconds), (long) (used.main / seconds), (long) (used.allocated / seconds), 0);
                then.run();
            }, 100L);
        }, 60L);
    }

    private void searches(String name, World world, int total, int parallel, Consumer<Void> then) {
        long[] took = new long[total];
        int[] state = new int[3]; // started, finished, found
        ticks.clear();
        Sample start = now();
        Runnable[] next = new Runnable[1];
        next[0] = () -> {
            int index = state[0]++;
            long from = System.nanoTime();
            // straight from the finder, so ready spots play no part
            rtpie.finder().find(world, rtpie.config().rules(world.getName(), null).search(), null, true).whenComplete((found, error) -> Bukkit.getScheduler().runTask(this, () -> {
                took[index] = System.nanoTime() - from;
                state[1]++;
                if (error == null && found.spot() != null) state[2]++;
                if (state[0] < total) next[0].run();
                else if (state[1] == total) {
                    report(name, total, state[2], took, now().since(start));
                    Bukkit.getScheduler().runTaskLater(this, () -> then.accept(null), 40L);
                }
            }));
        };
        for (int i = 0; i < parallel; i++) next[0].run();
    }

    private void report(String name, int total, int found, long[] took, Sample used) {
        double seconds = used.wall / 1e9;
        Arrays.sort(took);
        List<Double> sorted = new ArrayList<>(ticks);
        sorted.sort(null);
        double spots = Math.max(1, found);
        results.add(String.format(Locale.ROOT, "{\"name\":\"%s\",\"searches\":%d,\"found\":%d,\"seconds\":%.2f,\"chunks_per_spot\":%.2f,"
                        + "\"process_cpu_ms_per_spot\":%.1f,\"main_cpu_ms_per_spot\":%.3f,\"main_alloc_kb_per_spot\":%.1f,"
                        + "\"latency_ms_p50\":%.0f,\"latency_ms_p95\":%.0f,\"latency_ms_max\":%.0f,\"tick_ms_p99\":%.2f,\"tick_ms_max\":%.2f}",
                name, total, found, seconds, used.chunks / spots,
                (used.process - idlePerSecond.process * seconds) / 1e6 / spots,
                (used.main - idlePerSecond.main * seconds) / 1e6 / spots,
                (used.allocated - idlePerSecond.allocated * seconds) / 1024 / spots,
                took[total / 2] / 1e6, took[(int) (total * 0.95)] / 1e6, took[total - 1] / 1e6,
                sorted.get((int) (sorted.size() * 0.99)), sorted.get(sorted.size() - 1)));
        getLogger().info(results.get(results.size() - 1));
    }

    /** What a scoreboard costs: a placeholder that is read for a player, through PlaceholderAPI like any other plugin does. */
    private void placeholders() {
        World world = Bukkit.getWorld("world");
        UUID id = UUID.randomUUID();
        Location at = new Location(world, 0, 100, 0);
        Player player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class}, (self, method, args) ->
                switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getWorld" -> world;
                    case "getLocation" -> at;
                    case "getName" -> "Bench";
                    case "getPlayer" -> self;
                    case "isOnline" -> true;
                    case "hasPermission" -> false;
                    case "hashCode" -> 1;
                    case "equals" -> self == args[0];
                    default -> null;
                });
        rtpie.cooldowns().start(id);
        String placeholder = "%rtpie_cooldown%";
        String read = PlaceholderAPI.setPlaceholders(player, placeholder);
        if (read.startsWith("%")) throw new IllegalStateException("the placeholder does not work: " + read);
        perOperation("placeholder read", 100_000, () -> PlaceholderAPI.setPlaceholders(player, placeholder));
        // the share of that which is PlaceholderAPI itself
        perOperation("placeholder read, PlaceholderAPI alone", 100_000, () -> PlaceholderAPI.setPlaceholders(player, "%nosuchplugin_cooldown%"));
    }

    private void cooldownSave() {
        for (int i = 0; i < 10_000; i++) rtpie.cooldowns().start(new UUID(7, i));
        for (int i = 0; i < 5; i++) {
            rtpie.cooldowns().start(new UUID(7, i));
            rtpie.cooldowns().save(60);
        }
        perOperation("saving 10,000 cooldowns", 10, () -> {
            rtpie.cooldowns().start(new UUID(7, 1));
            rtpie.cooldowns().save(60);
        });
    }

    private void perOperation(String name, int count, Runnable operation) {
        for (int i = 0; i < count; i++) operation.run();
        double bestTime = Double.MAX_VALUE;
        double bytes = 0;
        for (int round = 0; round < 5; round++) {
            Sample start = now();
            for (int i = 0; i < count; i++) operation.run();
            Sample used = now().since(start);
            bestTime = Math.min(bestTime, used.wall / (double) count);
            bytes = used.allocated / (double) count;
        }
        results.add(String.format(Locale.ROOT, "{\"name\":\"%s\",\"ns_per_op\":%.0f,\"bytes_per_op\":%.0f}", name, bestTime, bytes));
        getLogger().info(results.get(results.size() - 1));
    }

    private void finish() {
        String json = String.format(Locale.ROOT, "{\"version\":\"%s\",\"server\":\"%s\",\"java\":\"%s\",\"processors\":%d,\"heap_mb\":%d,\"results\":[\n%s\n]}\n",
                rtpie.getPluginMeta().getVersion(), Bukkit.getVersion(), System.getProperty("java.version"),
                Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory() >> 20, String.join(",\n", results));
        try {
            Files.writeString(Path.of("bench-results.json"), json);
        } catch (IOException e) {
            getLogger().severe("could not write the results: " + e);
        }
        Bukkit.shutdown();
    }
}
