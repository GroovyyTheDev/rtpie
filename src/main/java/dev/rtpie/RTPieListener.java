package dev.rtpie;

import dev.rtpie.config.Config;
import dev.rtpie.teleport.Teleports.Cause;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

/** Teleports that players do not ask for, and what can happen to a player around a teleport. */
final class RTPieListener implements Listener {

    /** Folia does not call the respawn event. */
    private static final boolean FOLIA = classExists("io.papermc.paper.threadedregions.RegionizedServer");
    /** After sleeping, players get up right next to the bed. */
    private static final int BED_DISTANCE = 3;

    private final RTPiePlugin plugin;

    RTPieListener(RTPiePlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    void onJoin(PlayerJoinEvent event) {
        Config config = plugin.config();
        if (config.firstJoin && !event.getPlayer().hasPlayedBefore()) sendSoon(event.getPlayer(), config.firstJoinWorld, 20);
    }

    @EventHandler
    void onRespawn(PlayerRespawnEvent event) {
        Config config = plugin.config();
        // coming back from the End is a respawn too
        if (!config.respawn || event.getRespawnReason() != PlayerRespawnEvent.RespawnReason.DEATH) return;
        if (config.respawnRespectsBed && (event.isBedSpawn() || event.isAnchorSpawn())) return;
        sendSoon(event.getPlayer(), event.getRespawnLocation().getWorld().getName(), 2);
    }

    /** The same for Folia: waits until the player is alive again. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    void onDeath(PlayerDeathEvent event) {
        if (!FOLIA || !plugin.config().respawn) return;
        Player player = event.getPlayer();
        player.getScheduler().runAtFixedRate(plugin, task -> {
            if (player.isDead()) return;
            task.cancel();
            if (plugin.config().respawnRespectsBed && isNextToBed(player.getLocation())) return;
            sendSoon(player, player.getWorld().getName(), 2);
        }, null, 1, 5);
    }

    // A bed that happens to stand at the world spawn counts too. The API only says where the player's own bed is
    // by looking at its blocks, which Folia does not allow from far away.
    private static boolean isNextToBed(Location at) {
        for (int x = -BED_DISTANCE; x <= BED_DISTANCE; x++) {
            for (int y = -2; y <= 1; y++) {
                for (int z = -BED_DISTANCE; z <= BED_DISTANCE; z++) {
                    Material block = at.getWorld().getType(at.getBlockX() + x, at.getBlockY() + y, at.getBlockZ() + z);
                    if (Tag.BEDS.isTagged(block) || block == Material.RESPAWN_ANCHOR) return true;
                }
            }
        }
        return false;
    }

    private static boolean classExists(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    /** A moment later, when the player has finished arriving. */
    private void sendSoon(Player player, String world, long ticks) {
        player.getScheduler().execute(plugin, () -> plugin.teleports().request(player, world, null, Cause.SERVER), null, ticks);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (plugin.teleports().isLandingDamage(player, event.getCause())) event.setCancelled(true);
        else if (plugin.config().cancelOnDamage && hurts(event)) plugin.teleports().cancel(player, "delay-cancelled-damage");
    }

    /** The final damage is 0 when the extra hearts of a golden apple take all of it. */
    @SuppressWarnings("deprecation") // there is nothing else that tells
    static boolean hurts(EntityDamageEvent event) {
        return event.getFinalDamage() > 0 || event.getDamage(EntityDamageEvent.DamageModifier.ABSORPTION) < 0;
    }

    @EventHandler
    void onQuit(PlayerQuitEvent event) {
        plugin.teleports().forget(event.getPlayer());
    }

    @EventHandler
    void onWorldLoad(WorldLoadEvent event) {
        plugin.cache().watch(event.getWorld());
    }

    @EventHandler
    void onWorldUnload(WorldUnloadEvent event) {
        plugin.cache().forget(event.getWorld());
    }
}
