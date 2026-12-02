package io.github.spawnmap.area;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AreaTest {

    @Test
    void regionsCoverMinus2To1() {
        List<RegionPos> expected = new ArrayList<>();
        for (int rx = -2; rx <= 1; rx++) {
            for (int rz = -2; rz <= 1; rz++) {
                expected.add(new RegionPos(rx, rz));
            }
        }
        List<RegionPos> regions = new Area(-1000, 1000, -1000, 1000).regions();
        assertEquals(16, regions.size());
        assertEquals(expected, regions);
    }

    @Test
    void containsBlockIsInclusive() {
        Area area = new Area(-1000, 1000, -1000, 1000);
        assertTrue(area.containsBlock(-1000, 0));
        assertTrue(area.containsBlock(1000, 1000));
        assertFalse(area.containsBlock(-1001, 0));
        assertFalse(area.containsBlock(0, 1001));
    }

    @Test
    void intersectsRegion() {
        Area area = new Area(-1000, 1000, -1000, 1000);
        assertFalse(area.intersectsRegion(-3, 0));
        assertTrue(area.intersectsRegion(-2, 0));
        assertTrue(area.intersectsRegion(1, 1));
        assertFalse(area.intersectsRegion(2, 0));
    }

    @Test
    void degenerateAreaIsOneRegion() {
        assertEquals(List.of(new RegionPos(0, 0)), new Area(5, 5, 5, 5).regions());
    }

    @Test
    void rejectsInvalid() {
        assertThrows(IllegalArgumentException.class, () -> new Area(10, 5, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Area(0, 0, 10, 5));
        assertThrows(IllegalArgumentException.class, () -> new Area(0, 31_000_000, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Area(-31_000_000, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Area(0, 0, 0, 31_000_000));
    }

    @Test
    void regionCountDoesNotMaterializeOrOverflow() {
        assertEquals(16L, new Area(-1000, 1000, -1000, 1000).regionCount());
        assertEquals(13_733_027_344L, new Area(-30_000_000, 30_000_000, -30_000_000, 30_000_000).regionCount());
    }
}
