package dev.rtpie.teleport;

import dev.rtpie.RTPiePlugin;
import dev.rtpie.TimeFormat;
import dev.rtpie.api.RTPiePreTeleportEvent;
import dev.rtpie.api.RTPieTeleportEvent;
import dev.rtpie.config.Config;
import dev.rtpie.config.Rules;
import dev.rtpie.hooks.Money;
import dev.rtpie.search.SpotFinder;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.permissions.Permissible;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * A teleport from the command to the landing: may the player go, wait out the delay while a spot is found, pay, go.
 * <p>
 * Each teleport is one {@link Journey}. Everything that touches a player runs on the thread that owns that player, which
 * is the main thread on Paper and the thread of the player's region on Folia.
 */
public final class Teleports {

    private static final int COUNTDOWN_TICKS = 5;
    private static final long FREE_FALL_MILLIS = 60_000;
    /** After a teleport that was cancelled, if its search was for nothing. */
    private static final int PAUSE_MILLIS = 10_000;
    private static final long TICK_NANOS = 50_000_000;
    private static final int LEAVING_PER_TICK = 2;

    /** Who wants a teleport. Only {@link #PLAYER} needs permissions and has a cooldown, a cost and a delay. */
    public enum Cause {
        PLAYER,
        /** {@code /rtpie send}. */
        SENT,
        /** A first join or a respawn, if the owner wants that to be random. */
        SERVER
    }

    /** One teleport on its way. A player has at most one, and it ends by being taken out of {@link #journeys}. */
    private static final class Journey {
        final Player player;
        final World asked;
        /** Where {@link #asked} leads. */
        final World world;
        final Cause cause;
        final Rules rules;
        final double cost;
        final boolean startsCooldown;
        final Location start;
        /** Null once its spot is used or given back. */
        volatile @Nullable CompletableFuture<SpotFinder.Result> search;
        /** Whether someone else can use the spot. */
        volatile boolean keeps = false;
        /** The player has not left yet and could still be stopped. */
        volatile boolean cancellable = false;
        /** Set while the player still has to stand still. */
        volatile @Nullable ScheduledTask countdown;
        int waited = 0;

        Journey(Player player, World asked, World world, Cause cause, Rules rules, double cost, boolean startsCooldown) {
            this.player = player;
            this.asked = asked;
            this.world = world;
            this.cause = cause;
            this.rules = rules;
            this.cost = cost;
            this.startsCooldown = startsCooldown;
            this.start = player.getLocation();
        }
    }

    /** Until when a player who just arrived cannot be hurt by the landing itself. */
    private record Landing(long anyLanding, long fall) {
    }

    private final RTPiePlugin plugin;
    private final Map<UUID, Journey> journeys = new ConcurrentHashMap<>();
    private final Map<UUID, Landing> landings = new ConcurrentHashMap<>();
    /** Until when a player has to wait after a cancelled teleport. */
    private final Map<UUID, Long> pauses = new ConcurrentHashMap<>();
    /** When the next player can leave without making the tick of the others longer. */
    private long nextTurn = System.nanoTime();

    public Teleports(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Has to be called by the thread that owns the player.
     *
     * @param worldName the world that was asked for, or null for the one the player is in
     * @param biomeName the biome that was asked for, or null for any
     */
    public void request(Player player, @Nullable String worldName, @Nullable String biomeName, Cause cause) {
        boolean forced = cause != Cause.PLAYER;
        Config config = plugin.config();
        World asked = worldName == null ? player.getWorld() : Bukkit.getWorld(worldName);
        if (asked == null) {
            tell(player, "unknown-world", "world", worldName);
            return;
        }
        World world = Bukkit.getWorld(config.destination(asked.getName()));
        if (world == null) {
            tell(player, "unknown-world", "world", config.destination(asked.getName()));
            return;
        }

        NamespacedKey biome = biomeName == null ? null : NamespacedKey.fromString(biomeName.toLowerCase(Locale.ROOT));
        if (!forced) {
            if (!player.hasPermission("rtpie.use") || (biomeName != null && !mayChoose(player, biome))) {
                tell(player, "no-permission");
                return;
            }
            World forbidden = forbidden(player, asked, world, worldName != null);
            if (forbidden != null) {
                tell(player, "no-world-permission", "world", forbidden.getName());
                return;
            }
        }
        if (isOff(player, asked, world, cause)) {
            if (cause != Cause.SERVER) tell(player, "world-disabled", "world", asked.getName());
            return;
        }

        Rules rules = config.rules(world.getName(), player);
        if (biomeName != null && (biome == null || !plugin.finder().biomes(world, rules.search()).contains(biome))) {
            tell(player, "unknown-biome", "biome", biomeName, "world", world.getName());
            return;
        }
        long left = forced ? 0 : waiting(player, world);
        if (left > 0) {
            tell(player, "cooldown", "time", TimeFormat.format(left));
            return;
        }
        Money money = rules.cost() > 0 && !forced && !player.hasPermission("rtpie.bypass.cost") ? plugin.money() : null;
        double cost = money == null ? 0 : rules.cost();
        if (money != null && !money.has(player, cost)) {
            tell(player, "not-enough-money", "cost", money.format(cost));
            return;
        }

        Journey journey = new Journey(player, asked, world, cause, rules, cost, !forced && hasCooldown(player, rules));
        Journey other = journeys.get(player.getUniqueId());
        if (forced && other != null && other.cancellable) drop(other);
        if (journeys.putIfAbsent(player.getUniqueId(), journey) != null) {
            tell(player, "already-teleporting");
            return;
        }

        // the search starts right away, so the delay hides most of it
        CompletableFuture<SpotFinder.Result> search = biome == null ? plugin.cache().take(world, rules.search(), journey.start)
                : plugin.finder().findBiome(world, rules.search(), biome, journey.start);
        journey.search = search;
        journey.keeps = biome == null && plugin.cache().keeps(world, rules.search());
        if (forced || rules.delay() == 0 || player.hasPermission("rtpie.bypass.delay")) {
            landWhenFound(journey, search);
            return;
        }
        journey.cancellable = true;
        tell(player, "delay-start", "seconds", String.valueOf(rules.delay()));
        // the server gives up on the task of a player who stays dead
        journey.countdown = player.getScheduler().runAtFixedRate(plugin, task -> countDown(journey, search), () -> drop(journey),
                COUNTDOWN_TICKS, COUNTDOWN_TICKS);
        if (journey.countdown == null) drop(journey); // they are leaving
    }

    /**
     * Whether a player has the permissions for a teleport.
     *
     * @param world where the one that was asked for leads
     * @param named whether the player named the world. The one they stand in needs no permission, unless it leads elsewhere
     */
    public boolean mayGo(Player player, World asked, World world, boolean named, @Nullable NamespacedKey biome) {
        return player.hasPermission("rtpie.use") && (biome == null || mayChoose(player, biome)) && forbidden(player, asked, world, named) == null;
    }

    /** The one of the two worlds that a player has no permission for, or null if they can go. */
    public @Nullable World forbidden(Permissible player, World asked, World world, boolean named) {
        boolean leaves = plugin.config().perWorldPermission && (named || !world.equals(asked));
        for (World one : List.of(asked, world)) {
            if ((leaves || plugin.config().needsPermission(one)) && !mayEnter(player, one)) return one;
        }
        return null;
    }

    /**
     * Whether nobody can go there, because one of the two worlds is off. The server still spreads players over the world
     * they join or respawn in, which gets nobody into a world that is off.
     */
    private boolean isOff(Player player, World asked, World world, Cause cause) {
        return !(plugin.isOn(asked) && plugin.isOn(world)) && !(cause == Cause.SERVER && world.equals(player.getWorld()));
    }

    /** Milliseconds until a player can teleport to this world again. */
    public long waiting(Player player, World world) {
        Rules rules = plugin.config().rules(world.getName(), player);
        if (!hasCooldown(player, rules)) return 0;
        long pause = pauses.getOrDefault(player.getUniqueId(), 0L) - System.currentTimeMillis();
        return Math.max(Math.max(0, pause), plugin.cooldown(player, world.getName(), rules));
    }

    private static boolean hasCooldown(Player player, Rules rules) {
        return rules.cooldown() > 0 && !player.hasPermission("rtpie.bypass.cooldown");
    }

    /** rtpie.biome is for all of them, and rtpie.biome.desert for one. */
    public static boolean mayChoose(Permissible player, @Nullable NamespacedKey biome) {
        String permission = "rtpie.biome." + (biome == null ? "" : biome.asMinimalString());
        return player.isPermissionSet(permission) ? player.hasPermission(permission) : player.hasPermission("rtpie.biome");
    }

    private static boolean mayEnter(Permissible player, World world) {
        String permission = "rtpie.world." + world.getName();
        return player.isPermissionSet(permission) ? player.hasPermission(permission) : player.hasPermission("rtpie.world.*");
    }

    private void countDown(Journey journey, CompletableFuture<SpotFinder.Result> search) {
        Player player = journey.player;
        if (plugin.config().cancelOnMove && moved(journey.start, player.getLocation())) {
            cancel(player, "delay-cancelled-move");
            return;
        }
        journey.waited += COUNTDOWN_TICKS;
        int left = journey.rules.delay() * 20 - journey.waited;
        if (left > 0) {
            if (left % 20 == 0) {
                player.sendActionBar(plugin.messages().component("countdown", "seconds", String.valueOf(left / 20)));
                sound(player, plugin.config().countdownSound);
            }
            return;
        }
        stopCountdown(journey);
        if (!search.isDone()) tell(player, "still-searching");
        landWhenFound(journey, search);
    }

    private static boolean moved(Location from, Location to) {
        return from.getBlockX() != to.getBlockX() || from.getBlockY() != to.getBlockY() || from.getBlockZ() != to.getBlockZ()
                || !from.getWorld().equals(to.getWorld());
    }

    private static void stopCountdown(Journey journey) {
        ScheduledTask countdown = journey.countdown;
        journey.countdown = null;
        if (countdown != null) countdown.cancel();
    }

    /** Stops a teleport that had a delay and has not left yet. Does nothing if there is none. */
    public void cancel(Player player, String reason) {
        Journey journey = journeys.get(player.getUniqueId());
        if (journey == null || !journey.cancellable) return;
        if (!journey.keeps) pauses.put(player.getUniqueId(), System.currentTimeMillis() + PAUSE_MILLIS);
        drop(journey);
        tell(player, reason);
    }

    /** Ends a journey that did not get anywhere. Its spot goes to the next player. */
    private void drop(Journey journey) {
        stopCountdown(journey);
        end(journey);
        CompletableFuture<SpotFinder.Result> search = journey.search;
        journey.search = null;
        if (search == null) return;
        if (!journey.keeps) {
            search.cancel(false);
            return;
        }
        search.thenAccept(result -> giveBack(journey, result));
    }

    private void giveBack(Journey journey, SpotFinder.Result result) {
        plugin.cache().giveBack(journey.world, journey.rules.search(), result);
    }

    /** The player left. Whatever is still running for them finds its journey gone and stops. */
    public void forget(Player player) {
        Journey journey = journeys.get(player.getUniqueId());
        if (journey != null) drop(journey);
        landings.remove(player.getUniqueId());
        pauses.values().removeIf(until -> until < System.currentTimeMillis()); // rejoining does not end one
    }

    private void landWhenFound(Journey journey, CompletableFuture<SpotFinder.Result> search) {
        search.whenComplete((result, error) -> {
            int ticks = error == null && result.spot() != null ? turn() : 0;
            if (ticks == 0) onPlayerThread(journey.player, () -> land(journey, result, error));
            else if (plugin.isEnabled()) journey.player.getScheduler().execute(plugin, () -> land(journey, result, error), null, ticks);
        });
    }

    /** In how many ticks a player can leave. A large group in one tick would be felt by everyone on the server. */
    private synchronized int turn() {
        long now = System.nanoTime();
        long turn = Math.max(now, nextTurn);
        nextTurn = turn + TICK_NANOS / LEAVING_PER_TICK;
        return (int) ((turn - now) / TICK_NANOS);
    }

    private void land(Journey journey, @Nullable SpotFinder.Result result, @Nullable Throwable error) {
        if (journeys.get(journey.player.getUniqueId()) != journey) return;
        journey.cancellable = false;
        journey.search = null;
        boolean leaving = false;
        try {
            if (error != null) plugin.getLogger().log(Level.WARNING, "The search for " + journey.player.getName() + " failed", error);
            if (error != null || result.spot() == null) tell(journey.player, "failed");
            else if (isOff(journey.player, journey.asked, journey.world, journey.cause)) tell(journey.player, "world-disabled", "world", journey.asked.getName());
            else leaving = leave(journey, result.spot().clone());
            if (error == null && !leaving && journey.keeps) giveBack(journey, result);
        } catch (RuntimeException problem) {
            plugin.getLogger().log(Level.WARNING, "The teleport of " + journey.player.getName() + " failed", problem);
        } finally {
            if (!leaving) end(journey);
        }
    }

    /** @return true once the player is on the way and {@link #arrive} will end the journey */
    private boolean leave(Journey journey, Location spot) {
        Player player = journey.player;
        spot.setRotation(player.getLocation().getYaw(), player.getLocation().getPitch());
        // in a cave there is rock above the spot
        boolean falls = journey.rules.freeFall() > 0 && !journey.rules.search().inCaves(journey.world.getEnvironment());
        if (falls) spot.setY(Math.min(spot.getY() + journey.rules.freeFall(), journey.world.getMaxHeight() - 1));

        RTPiePreTeleportEvent event = new RTPiePreTeleportEvent(player, spot);
        if (!event.callEvent()) return false;
        Location destination = event.getDestination();

        Money money = journey.cost > 0 ? plugin.money() : null;
        if (money != null && !money.withdraw(player, journey.cost)) {
            tell(player, "not-enough-money", "cost", money.format(journey.cost));
            return false;
        }

        player.leaveVehicle();
        player.eject(); // a player who carries someone cannot be teleported
        Location from = player.getLocation();
        player.teleportAsync(destination).whenComplete((moved, error) -> {
            if (error == null && moved) {
                onPlayerThread(player, () -> arrive(journey, from, destination, falls, money));
                return;
            }
            // the player may have left the server, so this cannot wait for them
            Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
                if (money != null) money.deposit(player, journey.cost);
                end(journey);
                tell(player, "failed");
            });
        });
        return true;
    }

    private void arrive(Journey journey, Location from, Location to, boolean falls, @Nullable Money money) {
        end(journey);
        Player player = journey.player;
        Config config = plugin.config();
        if (journey.startsCooldown) plugin.cooldowns().start(player.getUniqueId(), journey.world.getName());
        long now = System.currentTimeMillis();
        landings.put(player.getUniqueId(), new Landing(now + config.landingProtection * 1000L, falls ? now + FREE_FALL_MILLIS : 0));

        sound(player, config.arriveSound);
        String[] place = {"world", to.getWorld().getName(), "x", String.valueOf(to.getBlockX()),
                "y", String.valueOf(to.getBlockY()), "z", String.valueOf(to.getBlockZ())};
        if (plugin.messages().has("title.title") || plugin.messages().has("title.subtitle")) {
            player.showTitle(Title.title(plugin.messages().component("title.title", place), plugin.messages().component("title.subtitle", place),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(2), Duration.ofMillis(500))));
        }
        tell(player, "teleported", place);
        if (money != null) tell(player, "charged", "cost", money.format(journey.cost));

        if (!journey.rules.commands().isEmpty()) {
            Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
                for (String command : journey.rules.commands()) {
                    boolean known = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replaceFirst("^/", "").replace("%player%", player.getName())
                            .replace("%world%", place[1]).replace("%x%", place[3]).replace("%y%", place[5]).replace("%z%", place[7]));
                    if (!known) plugin.getLogger().warning("config.yml: commands: there is no command '" + command + "'");
                }
            });
        }
        new RTPieTeleportEvent(player, from, to).callEvent();
    }

    private void end(Journey journey) {
        journeys.remove(journey.player.getUniqueId(), journey);
    }

    private void onPlayerThread(Player player, Runnable task) {
        if (Bukkit.isOwnedByCurrentRegion(player)) task.run();
        else if (plugin.isEnabled()) player.getScheduler().execute(plugin, task, null, 1);
    }

    /**
     * Whether damage is part of a landing: the end of a free fall, or in the first seconds any fall or being stuck in a
     * block. Never damage from someone else, so a teleport is no way out of a fight.
     */
    public boolean isLandingDamage(Player player, DamageCause cause) {
        Landing landing = landings.get(player.getUniqueId());
        if (landing == null) return false;
        long now = System.currentTimeMillis();
        if (now >= Math.max(landing.anyLanding, landing.fall)) {
            landings.remove(player.getUniqueId());
            return false;
        }
        if (cause == DamageCause.FALL && now < landing.fall) {
            landings.put(player.getUniqueId(), new Landing(landing.anyLanding, 0)); // only the one fall
            return true;
        }
        return now < landing.anyLanding
                && (cause == DamageCause.FALL || cause == DamageCause.SUFFOCATION || cause == DamageCause.FLY_INTO_WALL);
    }

    private void tell(Player player, String message, String... placeholders) {
        plugin.messages().send(player, message, placeholders);
    }

    private static void sound(Player player, String sound) {
        if (!sound.isEmpty()) player.playSound(player.getLocation(), sound, 1, 1);
    }
}
