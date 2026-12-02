package com.mapsyncer.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

class HashUtilsTest {
    @Test
    void rejectsNull() {
        assertFalse(HashUtils.isValidRegionZip((byte[]) null));
    }

    @Test
    void rejectsTooShort() {
        assertFalse(HashUtils.isValidRegionZip(new byte[21]));
    }

    @Test
    void rejectsZipWithoutEndOfCentralDirectory() throws Exception {
        byte[] zip = validZip();
        byte[] truncated = java.util.Arrays.copyOf(zip, zip.length - 22);
        assertFalse(HashUtils.isValidRegionZip(truncated));
    }

    @Test
    void acceptsCompleteZip() throws Exception {
        assertTrue(HashUtils.isValidRegionZip(validZip()));
    }

    private static byte[] validZip() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("cache.xwmc"));
            zip.write("data".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return out.toByteArray();
    }
}
