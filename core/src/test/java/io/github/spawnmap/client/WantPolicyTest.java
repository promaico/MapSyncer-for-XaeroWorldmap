package io.github.spawnmap.client;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WantPolicyTest {
    @TempDir Path root;
    Path mw;
    ClientLedger ledger;
    final RegionKey key = new RegionKey("minecraft:overworld", Integer.MAX_VALUE, 1, 2);

    @BeforeEach
    void setUp() throws Exception {
        mw = root.resolve("mw");
        Files.createDirectories(mw);
        ledger = ClientLedger.load(root.resolve("spawnmap-ledger.json"));
    }

    static String sha(byte[] b) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
    }

    RegionEntry offer(String sha) {
        return new RegionEntry(key, sha, 100);
    }

    String rel() {
        return ledger.relativePath(XaeroPaths.regionFile(mw, key));
    }

    @Test
    void missingFileIsWanted() throws Exception {
        assertEquals(List.of(key), WantPolicy.wanted(List.of(offer(sha(new byte[] {1}))), mw, ledger));
    }

    @Test
    void fileEqualToLedgerAndOfferDiffersIsWanted() throws Exception {
        byte[] ours = "ours".getBytes(StandardCharsets.UTF_8);
        Files.write(XaeroPaths.regionFile(mw, key), ours);
        ledger.record(rel(), sha(ours));
        assertEquals(List.of(key), WantPolicy.wanted(List.of(offer(sha(new byte[] {9}))), mw, ledger));
    }

    @Test
    void fileModifiedByPlayerIsNotWanted() throws Exception {
        Files.write(XaeroPaths.regionFile(mw, key), "theirs".getBytes(StandardCharsets.UTF_8));
        ledger.record(rel(), sha("ours".getBytes(StandardCharsets.UTF_8)));
        assertTrue(WantPolicy.wanted(List.of(offer(sha(new byte[] {9}))), mw, ledger).isEmpty());
    }

    @Test
    void presentWithoutLedgerEntryIsWantedOnce() throws Exception {
        Files.write(XaeroPaths.regionFile(mw, key), "explored before SpawnMap".getBytes(StandardCharsets.UTF_8));
        assertEquals(List.of(key), WantPolicy.wanted(List.of(offer(sha(new byte[] {9}))), mw, ledger));
    }

    @Test
    void offerEqualToFileIsNotWanted() throws Exception {
        byte[] ours = "ours".getBytes(StandardCharsets.UTF_8);
        Files.write(XaeroPaths.regionFile(mw, key), ours);
        ledger.record(rel(), sha(ours));
        assertTrue(WantPolicy.wanted(List.of(offer(sha(ours))), mw, ledger).isEmpty());
    }

    @Test
    void oversizedFileIsNeverOurs() throws Exception {
        byte[] big = new byte[Limits.MAX_REGION_BYTES + 1];
        Files.write(XaeroPaths.regionFile(mw, key), big);
        ledger.record(rel(), sha(big));
        assertTrue(WantPolicy.wanted(List.of(offer(sha(new byte[] {9}))), mw, ledger).isEmpty());
    }
}
