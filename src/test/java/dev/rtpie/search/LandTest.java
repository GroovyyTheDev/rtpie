package dev.rtpie.search;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LandTest {

    private final Location spot = new Location(null, 0, 70, 0);
    private final Location other = new Location(null, 40, 70, 40);
    private final Land land = new Land(spot, List.of(other));

    @Test
    void itIsOnlySharedRightAfterSomeoneTookIt() {
        assertNull(land.share());
        land.take(System.nanoTime() - TimeUnit.SECONDS.toNanos(31)); // someone may have built a house by now
        assertNull(land.share());
        land.take(System.nanoTime());
        assertEquals(other, land.share());
        assertNull(land.share());
    }

    @Test
    void itIsAsGoodAsNewIfNobodyCame() {
        land.take(System.nanoTime());
        assertTrue(land.giveBack(spot));
        assertNull(land.share());
    }

    @Test
    void aSpotNextToSomeoneIsNotReadyForLater() {
        land.take(System.nanoTime());
        land.share();
        assertFalse(land.giveBack(spot));
        assertEquals(spot, land.share()); // but the others in the group can have it
        assertFalse(land.giveBack(other));
    }
}
