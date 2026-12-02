package io.github.spawnmap.area;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Wraps serialized Xaero region data in the zip layout Xaero expects: one entry named
 * {@code region.xaero}, default deflate compression (identical to upstream MapSyncer's XaeroWriter).
 */
public final class RegionZip {

    public static final String ENTRY_NAME = "region.xaero";

    private RegionZip() {}

    public static byte[] wrap(byte[] xaeroData) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(xaeroData.length / 2 + 128);
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            zos.putNextEntry(new ZipEntry(ENTRY_NAME));
            zos.write(xaeroData);
            zos.closeEntry();
        }
        return out.toByteArray();
    }
}
