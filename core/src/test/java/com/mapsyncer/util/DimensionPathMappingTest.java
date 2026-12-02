package com.mapsyncer.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DimensionPathMappingTest {
    private DimensionPathMapping mapping;

    @BeforeEach
    void setUp() {
        DimensionPathMapping.resetInstance();
        mapping = DimensionPathMapping.getInstance();
        mapping.initialize(26);
        mapping.clearDetectedMappings();
    }

    @Test
    void vanillaDimensionsMapToXaeroFolders() {
        assertEquals("null", mapping.toXaeroDimension("minecraft:overworld"));
        assertEquals("DIM-1", mapping.toXaeroDimension("minecraft:the_nether"));
        assertEquals("DIM1", mapping.toXaeroDimension("minecraft:the_end"));
    }

    @Test
    void customDimensionRoundTrips() {
        String xaero = mapping.toXaeroDimension("pack:one/two");
        assertFalse(xaero.contains("/"), "Xaero folder must be flat: " + xaero);
        assertTrue(DimensionPathMapping.isSafeXaeroFolder(xaero));
        assertEquals("pack:one/two", mapping.toServerDimension(xaero));
        assertEquals("pack:one/two", mapping.toServerDimension("pack$one%two"));
    }

    @Test
    void unsafeFoldersAreRejected() {
        for (String bad : new String[] {"..", "../null", "C:\\tmp", "/null", "pack$path/escape", "pack$path\\escape"}) {
            assertFalse(DimensionPathMapping.isSafeXaeroFolder(bad), "unsafe path accepted: " + bad);
        }
    }
}
