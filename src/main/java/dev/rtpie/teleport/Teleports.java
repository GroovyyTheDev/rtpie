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
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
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

    /** One teleport on its way. A player has at most one, and it ends by being taken out of {@link #journeys}. */
    private static final class Journey {
        final Player player;
        final World world;
        final Rules rules;
        final double cost;
        final boolean startsCooldown;
        final Location start;
        /** Set while the player still has to stand still. */
        volatile @Nullable ScheduledTask countdown;
        int waited = 0;

        Journey(Player player, World world, Rules rules, double cost, boolean startsCooldown) {
            this.player = player;
            this.world = world;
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

    public Teleports(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Has to be called by the thread that owns the player.
     *
     * @param worldName the world that was asked for, or null for the one the player is in
     * @param biomeName the biome that was asked for, or null for any
     * @param forced    sent by an admin or the server: no permissions, cooldown, cost or delay
     */
    public void request(Player player, @Nullable String worldName, @Nullable String biomeName, boolean forced) {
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

        if (!forced) {
            if (!player.hasPermission("rtpie.use") || (biomeName != null && !player.hasPermission("rtpie.biome"))) {
                tell(player, "no-permission");
                return;
            }
            // the world the player stands in needs no permission of its own, unless it leads somewhere else
            boolean leaves = worldName != null || !world.equals(asked);
            if (config.perWorldPermission && leaves && !(mayEnter(player, asked) && mayEnter(player, world))) {
                tell(player, "no-world-permission", "world", world.getName());
                return;
            }
            if (!config.isEnabled(asked.getName()) || !config.isEnabled(world.getName())) {
                tell(player, "world-disabled", "world", asked.getName());
                return;
            }
        }

        Rules rules = config.rules(world.getName(), player);
        NamespacedKey biome = biomeName == null ? null : NamespacedKey.fromString(biomeName.toLowerCase(Locale.ROOT));
        if (biomeName != null && (biome == null || !plugin.finder().biomes(world, rules.search()).contains(biome))) {
            tell(player, "unknown-biome", "biome", biomeName, "world", world.getName());
            return;
        }
        boolean cooldown = !forced && rules.cooldown() > 0 && !player.hasPermission("rtpie.bypass.cooldown");
        if (cooldown) {
            long left = plugin.cooldowns().remaining(player.getUniqueId(), rules.cooldown());
            if (left > 0) {
                tell(player, "cooldown", "time", TimeFormat.format(left));
                return;
            }
        }
        Money money = rules.cost() > 0 && !forced && !player.hasPermission("rtpie.bypass.cost") ? plugin.money() : null;
        double cost = money == null ? 0 : rules.cost();
        if (money != null && !money.has(player, cost)) {
            tell(player, "not-enough-money", "cost", money.format(cost));
            return;
        }

        Journey journey = new Journey(player, world, rules, cost, cooldown);
        if (journeys.putIfAbsent(player.getUniqueId(), journey) != null) {
            tell(player, "already-teleporting");
            return;
        }

        // the search starts right away, so the delay hides most of it
        CompletableFuture<SpotFinder.Result> search = (biome == null ? plugin.cache().take(world, rules.search(), journey.start)
                : plugin.finder().findBiome(world, rules.search(), biome, journey.start)).orTimeout(60, TimeUnit.SECONDS);
        if (forced || rules.delay() == 0 || player.hasPermission("rtpie.bypass.delay")) {
            landWhenFound(journey, search);
            return;
        }
        tell(player, "delay-start", "seconds", String.valueOf(rules.delay()));
        journey.countdown = player.getScheduler().runAtFixedRate(plugin, task -> countDown(journey, search), null,
                COUNTDOWN_TICKS, COUNTDOWN_TICKS);
    }

    private static boolean mayEnter(Player player, World world) {
        return player.hasPermission("rtpie.world.*") || player.hasPermission("rtpie.world." + world.getName());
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

    /** Stops a teleport that is still in its delay. Does nothing if there is none. */
    public void cancel(Player player, String reason) {
        Journey journey = journeys.get(player.getUniqueId());
        if (journey == null || journey.countdown == null) return;
        stopCountdown(journey);
        journeys.remove(player.getUniqueId(), journey);
        tell(player, reason);
    }

    /** The player left. Whatever is still running for them finds its journey gone and stops. */
    public void forget(Player player) {
        Journey journey = journeys.remove(player.getUniqueId());
        if (journey != null) stopCountdown(journey);
        landings.remove(player.getUniqueId());
    }

    private void landWhenFound(Journey journey, CompletableFuture<SpotFinder.Result> search) {
        search.whenComplete((result, error) -> onPlayerThread(journey.player, () -> {
            if (journeys.get(journey.player.getUniqueId()) != journey) return;
            boolean leaving = false;
            try {
                if (error != null) plugin.getLogger().log(Level.WARNING, "The search for " + journey.player.getName() + " broke", error);
                if (error != null || result.spot() == null) tell(journey.player, "failed");
                else leaving = leave(journey, result.spot().clone());
            } catch (RuntimeException problem) {
                plugin.getLogger().log(Level.WARNING, "The teleport of " + journey.player.getName() + " broke", problem);
            } finally {
                if (!leaving) end(journey);
            }
        }));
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
        if (journey.startsCooldown) plugin.cooldowns().start(player.getUniqueId());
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
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("%player%", player.getName())
                            .replace("%world%", place[1]).replace("%x%", place[3]).replace("%y%", place[5]).replace("%z%", place[7]));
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
