package dev.rtpie;

import dev.rtpie.config.Config;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

/** Teleports that players do not ask for, and what can happen to a player around a teleport. */
final class RTPieListener implements Listener {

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

    /** A moment later, when the player has finished arriving. */
    private void sendSoon(Player player, String world, long ticks) {
        player.getScheduler().execute(plugin, () -> plugin.teleports().request(player, world, true), null, ticks);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (plugin.teleports().isLandingDamage(player, event.getCause())) event.setCancelled(true);
        else if (plugin.config().cancelOnDamage && event.getFinalDamage() > 0) plugin.teleports().cancel(player, "delay-cancelled-damage");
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
