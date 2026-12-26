package dev.rtpie.hooks;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Asks the installed claim plugins whether a spot belongs to someone. Each check is in a class of its own, which Java
 * only loads when it is used, so none of these plugins has to be there.
 */
public final class Claims {

    private final Logger logger;
    private volatile Map<String, Predicate<Location>> checks = Map.of();

    public Claims(Logger logger) {
        this.logger = logger;
    }

    public void load() {
        Map<String, Predicate<Location>> found = new ConcurrentHashMap<>();
        add(found, "WorldGuard", spot -> WorldGuardRegions.has(spot));
        add(found, "GriefPrevention", spot -> GriefPreventionClaims.has(spot));
        add(found, "HuskClaims", spot -> HuskClaims.has(spot));
        add(found, "HuskTowns", spot -> HuskTowns.has(spot));
        add(found, "Towny", spot -> Towny.has(spot));
        add(found, "Lands", spot -> Lands.has(spot));
        add(found, "Residence", spot -> Residences.has(spot));
        add(found, "GriefDefender", spot -> GriefDefenderClaims.has(spot));
        checks = found; // at once, because on Folia other threads are asking meanwhile
    }

    private static void add(Map<String, Predicate<Location>> found, String plugin, Predicate<Location> check) {
        if (Bukkit.getPluginManager().isPluginEnabled(plugin)) found.put(plugin, check);
    }

    /** The claim plugins that are being asked. */
    public List<String> names() {
        return checks.keySet().stream().sorted().toList();
    }

    public boolean isClaimed(Location spot) {
        for (Map.Entry<String, Predicate<Location>> check : checks.entrySet()) {
            try {
                if (check.getValue().test(spot)) return true;
            } catch (Exception | LinkageError e) {
                // better no teleport than one into a claim
                check.setValue(any -> true);
                logger.log(Level.SEVERE, "Asking " + check.getKey() + " for claims failed, its version may not be supported. No teleports until"
                        + " /rtpie reload. To teleport without looking at claims, set avoid-claims: false in config.yml.", e);
                return true;
            }
        }
        return false;
    }

    private static final class WorldGuardRegions {
        static boolean has(Location spot) {
            return com.sk89q.worldguard.WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery()
                    .getApplicableRegions(com.sk89q.worldedit.bukkit.BukkitAdapter.adapt(spot)).size() > 0;
        }
    }

    private static final class GriefPreventionClaims {
        static boolean has(Location spot) {
            return me.ryanhamshire.GriefPrevention.GriefPrevention.instance.dataStore.getClaimAt(spot, true, null) != null;
        }
    }

    private static final class HuskClaims {
        static boolean has(Location spot) {
            return net.william278.huskclaims.api.BukkitHuskClaimsAPI.getInstance()
                    .getClaimAt(net.william278.huskclaims.BukkitHuskClaims.Adapter.adapt(spot)).isPresent();
        }
    }

    private static final class HuskTowns {
        static boolean has(Location spot) {
            return net.william278.husktowns.api.BukkitHuskTownsAPI.getInstance().getClaimAt(spot).isPresent();
        }
    }

    private static final class Towny {
        static boolean has(Location spot) {
            return !com.palmergames.bukkit.towny.TownyAPI.getInstance().isWilderness(spot);
        }
    }

    private static final class Lands {
        private static final me.angeschossen.lands.api.LandsIntegration API =
                me.angeschossen.lands.api.LandsIntegration.of(JavaPlugin.getProvidingPlugin(Claims.class));

        static boolean has(Location spot) {
            return API.getArea(spot) != null;
        }
    }

    private static final class Residences {
        static boolean has(Location spot) {
            return com.bekvon.bukkit.residence.Residence.getInstance().getResidenceManager().getByLoc(spot) != null;
        }
    }

    private static final class GriefDefenderClaims {
        static boolean has(Location spot) {
            com.griefdefender.api.claim.Claim claim = com.griefdefender.api.GriefDefender.getCore().getClaimAt(spot);
            return claim != null && !claim.isWilderness();
        }
    }
}
