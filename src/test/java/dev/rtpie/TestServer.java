package dev.rtpie;

import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Chunk;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.block.Biome;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.WorldInfo;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;

/** MockBukkit with the parts RTPie needs that it does not have: tasks that can be cancelled, and endless worlds. */
public final class TestServer extends ServerMock {

    private final GlobalRegionScheduler global = new Global();

    public static TestServer start() {
        return MockBukkit.mock(new TestServer());
    }

    public FlatWorld addFlatWorld(String name) {
        FlatWorld world = new FlatWorld(name);
        addWorld(world);
        return world;
    }

    public TestPlayer join(String name) {
        TestPlayer player = new TestPlayer(this, name);
        addPlayer(player);
        while (player.nextComponentMessage() != null) { } // what the server says to everyone who joins
        return player;
    }

    @Override
    public @NotNull GlobalRegionScheduler getGlobalRegionScheduler() {
        return global;
    }

    /** An endless flat world of grass, with an ocean or a desert wherever a test puts one. */
    public static final class FlatWorld extends WorldMock {
        public static final int GROUND = 70;

        public IntBinaryOperator ocean = (x, z) -> 0;
        /** What the generator says about the biome, which is the truth unless a test changes it. */
        public IntBinaryOperator generatorSaysOcean = (x, z) -> ocean.applyAsInt(x, z);
        public IntBinaryOperator desert = (x, z) -> 0;
        public Material ground = Material.GRASS_BLOCK;
        public int chunksLoaded = 0;
        private final Set<Long> loaded = ConcurrentHashMap.newKeySet();
        /** Chunks answer when this does. */
        public CompletableFuture<Chunk> chunk = CompletableFuture.completedFuture(null);

        FlatWorld(String name) {
            setName(name);
        }

        private boolean isOcean(int x, int z) {
            return ocean.applyAsInt(x, z) != 0;
        }

        @Override
        public @NotNull CompletableFuture<Chunk> getChunkAtAsync(int x, int z, boolean generate, boolean urgent) {
            chunksLoaded++;
            loaded.add(Chunk.getChunkKey(x, z));
            return chunk;
        }

        @Override
        public @NotNull Biome getComputedBiome(int x, int y, int z) {
            if (loaded.contains(Chunk.getChunkKey(x >> 4, z >> 4))) return getBiome(x, y, z); // no need to ask the generator
            return generatorSaysOcean.applyAsInt(x, z) != 0 ? Biome.DEEP_OCEAN : land(x, z);
        }

        @Override
        public @NotNull Biome getBiome(int x, int y, int z) {
            return isOcean(x, z) ? Biome.DEEP_OCEAN : land(x, z);
        }

        private Biome land(int x, int z) {
            return desert.applyAsInt(x, z) != 0 ? Biome.DESERT : Biome.PLAINS;
        }

        @Override
        public @Nullable BiomeProvider getBiomeProvider() {
            return null; // only worlds with a generator of their own have one
        }

        @Override
        public @NotNull BiomeProvider vanillaBiomeProvider() {
            return new BiomeProvider() {
                @Override
                public @NotNull Biome getBiome(@NotNull WorldInfo world, int x, int y, int z) {
                    return getComputedBiome(x, y, z);
                }

                @Override
                public @NotNull List<Biome> getBiomes(@NotNull WorldInfo world) {
                    return List.of(Biome.PLAINS, Biome.DESERT, Biome.DEEP_OCEAN, Biome.LUSH_CAVES);
                }
            };
        }

        @Override
        public int getHighestBlockYAt(int x, int z, @NotNull HeightMap heightMap) {
            return GROUND;
        }

        @Override
        public @NotNull Material getType(int x, int y, int z) {
            if (y > GROUND) return Material.AIR;
            return isOcean(x, z) ? Material.WATER : ground;
        }
    }

    public static final class TestPlayer extends PlayerMock {
        private final EntityScheduler scheduler = new Entity(this);
        /** What a teleport answers. */
        public boolean canTeleport = true;

        TestPlayer(ServerMock server, String name) {
            super(server, name, UUID.randomUUID());
        }

        @Override
        public @NotNull EntityScheduler getScheduler() {
            return scheduler;
        }

        @Override
        public @NotNull CompletableFuture<Boolean> teleportAsync(@NotNull org.bukkit.Location to,
                @NotNull org.bukkit.event.player.PlayerTeleportEvent.TeleportCause cause, io.papermc.paper.entity.TeleportFlag @NotNull ... flags) {
            return CompletableFuture.completedFuture(canTeleport && teleport(to, cause));
        }

        /** Every message since the last time this was asked, one per line. */
        public String messages() {
            StringBuilder all = new StringBuilder();
            for (Component message = nextComponentMessage(); message != null; message = nextComponentMessage()) {
                all.append(PlainTextComponentSerializer.plainText().serialize(message)).append('\n');
            }
            return all.toString();
        }
    }

    /** A task that knows the Bukkit task it runs as, so it can be cancelled. */
    private static final class Task implements ScheduledTask {
        private final Plugin plugin;
        private final boolean repeating;
        private BukkitTask task;

        Task(Plugin plugin, boolean repeating) {
            this.plugin = plugin;
            this.repeating = repeating;
        }

        static Task once(Plugin plugin, Runnable run, long delay) {
            Task task = new Task(plugin, false);
            task.task = plugin.getServer().getScheduler().runTaskLater(plugin, run, delay);
            return task;
        }

        static Task repeat(Plugin plugin, Consumer<ScheduledTask> run, long delay, long period) {
            Task task = new Task(plugin, true);
            task.task = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> run.accept(task), delay, period);
            return task;
        }

        @Override
        public @NotNull Plugin getOwningPlugin() {
            return plugin;
        }

        @Override
        public boolean isRepeatingTask() {
            return repeating;
        }

        @Override
        public @NotNull CancelledState cancel() {
            task.cancel();
            return CancelledState.CANCELLED_BY_CALLER;
        }

        @Override
        public @NotNull ExecutionState getExecutionState() {
            return task.isCancelled() ? ExecutionState.CANCELLED : ExecutionState.IDLE;
        }
    }

    private static final class Global implements GlobalRegionScheduler {
        @Override
        public void execute(@NotNull Plugin plugin, @NotNull Runnable run) {
            Task.once(plugin, run, 1);
        }

        @Override
        public @NotNull ScheduledTask run(@NotNull Plugin plugin, @NotNull Consumer<ScheduledTask> task) {
            return runDelayed(plugin, task, 1);
        }

        @Override
        public @NotNull ScheduledTask runDelayed(@NotNull Plugin plugin, @NotNull Consumer<ScheduledTask> task, long delay) {
            return Task.once(plugin, () -> task.accept(null), delay);
        }

        @Override
        public @NotNull ScheduledTask runAtFixedRate(@NotNull Plugin plugin, @NotNull Consumer<ScheduledTask> task, long delay, long period) {
            return Task.repeat(plugin, task, delay, period);
        }

        @Override
        public void cancelTasks(@NotNull Plugin plugin) {
            plugin.getServer().getScheduler().cancelTasks(plugin);
        }
    }

    private record Entity(TestPlayer player) implements EntityScheduler {
        @Override
        public boolean execute(@NotNull Plugin plugin, @NotNull Runnable run, @Nullable Runnable retired, long delay) {
            Task.once(plugin, () -> {
                if (player.isOnline()) run.run();
                else if (retired != null) retired.run();
            }, delay);
            return true;
        }

        @Override
        public @NotNull ScheduledTask run(@NotNull Plugin plugin, @NotNull Consumer<ScheduledTask> task, @Nullable Runnable retired) {
            return runDelayed(plugin, task, retired, 1);
        }

        @Override
        public @NotNull ScheduledTask runDelayed(@NotNull Plugin plugin, @NotNull Consumer<ScheduledTask> task, @Nullable Runnable retired, long delay) {
            return Task.once(plugin, () -> {
                if (player.isOnline()) task.accept(null);
            }, delay);
        }

        @Override
        public @NotNull ScheduledTask runAtFixedRate(@NotNull Plugin plugin, @NotNull Consumer<ScheduledTask> task, @Nullable Runnable retired, long delay, long period) {
            return Task.repeat(plugin, running -> {
                if (player.isOnline()) task.accept(running);
            }, delay, period);
        }
    }
}
