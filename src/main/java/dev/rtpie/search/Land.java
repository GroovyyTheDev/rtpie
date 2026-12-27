package dev.rtpie.search;

import org.bukkit.Location;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.TimeUnit;

/**
 * A ready spot with the land around it, and more spots on that land. Those are only for players who teleport right after
 * the first one: later on, someone may live there.
 */
public final class Land {

    private static final long NANOS_TO_SHARE = TimeUnit.SECONDS.toNanos(30);

    private final Location spot;
    private final Queue<Location> others;
    private boolean taken = false;
    private boolean shared = false;
    private long takenAt;

    Land(Location spot, List<Location> others) {
        this.spot = spot;
        this.others = new ArrayDeque<>(others);
    }

    Location spot() {
        return spot;
    }

    /** @param now of {@link System#nanoTime()} */
    synchronized void take(long now) {
        taken = true;
        takenAt = now;
    }

    /** Another spot on it, or null if there is none or the time for that is over. */
    synchronized @Nullable Location share() {
        if (!isShareable()) return null;
        shared = true;
        return others.poll();
    }

    synchronized boolean isShareable() {
        return taken && !others.isEmpty() && System.nanoTime() - takenAt < NANOS_TO_SHARE;
    }

    /**
     * Someone does not need their spot after all.
     *
     * @return whether nobody is on this land, so that it is as good as new
     */
    synchronized boolean giveBack(Location unused) {
        if (unused.equals(spot) && !shared) {
            taken = false;
            return true;
        }
        others.add(unused);
        return false;
    }
}
