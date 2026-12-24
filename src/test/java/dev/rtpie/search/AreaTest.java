package dev.rtpie.search;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AreaTest {

    private static Area area(boolean circle, int min, int max) {
        return new Area(circle, 1000, -500, min, max, 0, 100, false);
    }

    @Test
    void pointsStayInTheRing() {
        Random random = new Random(1);
        for (Area area : new Area[]{area(true, 300, 800), area(false, 300, 800)}) {
            for (int i = 0; i < 20_000; i++) {
                Area.Point point = area.random(random);
                assertTrue(area.contains(point.x(), point.z()), area + " " + point);
            }
        }
    }

    @Test
    void theRingHasAnInsideAndAnOutside() {
        assertFalse(area(false, 300, 800).contains(1000, -500));
        assertTrue(area(false, 300, 800).contains(1700, -1200)); // a corner of the square
        assertFalse(area(true, 300, 800).contains(1700, -1200)); // which a circle does not have
        assertFalse(area(false, 300, 800).contains(2000, -500));
    }

    @Test
    void everyBlockHasTheSameChance() {
        // half of the area lies beyond radius / sqrt(2), so half of the points should too
        Random random = new Random(3);
        for (boolean circle : new boolean[]{true, false}) {
            Area area = area(circle, 0, 1000);
            int far = 0;
            int total = 40_000;
            for (int i = 0; i < total; i++) {
                Area.Point point = area.random(random);
                double dx = Math.abs(point.x() - 1000);
                double dz = Math.abs(point.z() + 500);
                if ((circle ? Math.hypot(dx, dz) : Math.max(dx, dz)) > 1000 / Math.sqrt(2)) far++;
            }
            assertEquals(0.5, far / (double) total, 0.02);
        }
    }

    @Test
    void aSquareReachesAllFourSides() {
        Random random = new Random(4);
        Area area = area(false, 500, 501);
        int[] sides = new int[4];
        for (int i = 0; i < 4_000; i++) {
            Area.Point point = area.random(random);
            if (point.x() > 1490) sides[0]++;
            if (point.x() < 510) sides[1]++;
            if (point.z() > -10) sides[2]++;
            if (point.z() < -990) sides[3]++;
        }
        for (int side : sides) assertEquals(1_000, side, 200);
    }
}
