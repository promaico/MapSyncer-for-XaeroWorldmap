package io.github.spawnmap.client;

import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/** Decides which offered regions the client may safely request, without touching player data. */
public final class WantPolicy {
    private WantPolicy() {
    }

    /**
     * mapRoot is the Xaero map directory the region files live in (the "mw" directory of the matching
     * dimension). A region is wanted if
     * <ul>
     *   <li>its file is missing, or</li>
     *   <li>SpawnMap never wrote it (no ledger entry): the server's start snapshot replaces it once, even if the
     *       player explored there before installing SpawnMap, or</li>
     *   <li>the file is byte-for-byte what SpawnMap wrote last (per the ledger) and the offer is different.</li>
     * </ul>
     * Once SpawnMap has written a region, the player's later exploration of it is never overwritten.
     */
    public static List<RegionKey> wanted(List<RegionEntry> offered, Path mapRoot, ClientLedger ledger) {
        List<RegionKey> out = new ArrayList<>();
        for (RegionEntry entry : offered) {
            Path file;
            String rel;
            try {
                file = XaeroPaths.regionFile(mapRoot, entry.key());
                rel = ledger.relativePath(file);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (!Files.exists(file)) {
                out.add(entry.key());
                continue;
            }
            Optional<String> ours = ledger.writtenSha(rel);
            if (ours.isEmpty()) {
                out.add(entry.key());
                continue;
            }
            Optional<String> actual = fileSha(file);
            if (actual.isPresent() && actual.equals(ours) && !actual.get().equals(entry.sha256Hex())) {
                out.add(entry.key());
            }
        }
        return out;
    }

    /** Streamed SHA-256 of a file. Empty if unreadable or larger than a region can be (so it is not ours). */
    public static Optional<String> fileSha(Path file) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > Limits.MAX_REGION_BYTES) {
                return Optional.empty();
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            try (InputStream in = Files.newInputStream(file)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > Limits.MAX_REGION_BYTES) {
                        return Optional.empty();
                    }
                    md.update(buf, 0, n);
                }
            }
            return Optional.of(HexFormat.of().formatHex(md.digest()));
        } catch (IOException e) {
            return Optional.empty();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
