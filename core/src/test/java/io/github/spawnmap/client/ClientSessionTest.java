package io.github.spawnmap.client;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.protocol.Done;
import io.github.spawnmap.protocol.Hello;
import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.ProtocolCodec;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import io.github.spawnmap.protocol.Request;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientSessionTest {
    static final int SURFACE = Integer.MAX_VALUE;
    static final String HINT = "SpawnMap: Karte erscheint nach dem nächsten Join";

    @TempDir Path root;
    Path serverDir;
    Path ledgerFile;
    FakeBridge bridge;
    FakeChannel channel;
    List<String> chat;
    List<String> log;
    AtomicLong clock;
    ClientSession session;

    static class FakeBridge implements XaeroBridge {
        boolean available = true;
        boolean reloadResult = true;
        final Path serverDir;
        final List<String> reloads = new ArrayList<>();
        int mwDirCalls;

        FakeBridge(Path serverDir) {
            this.serverDir = serverDir;
        }

        @Override
        public boolean available() {
            return available;
        }

        @Override
        public Optional<Path> mwDir(String xaeroDimFolder) {
            mwDirCalls++;
            return available ? Optional.of(serverDir.resolve(xaeroDimFolder).resolve("mw$test")) : Optional.empty();
        }

        @Override
        public boolean reloadRegion(String xaeroDimFolder, int layer, int rx, int rz) {
            reloads.add(xaeroDimFolder + "/" + layer + "/" + rx + "_" + rz);
            return reloadResult;
        }
    }

    static final class FakeChannel implements ServerChannel {
        final List<Request> sent = new ArrayList<>();

        @Override
        public void send(Request request) {
            sent.add(request);
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        serverDir = root.resolve("xaero/world-map/Multiplayer_example.org");
        Files.createDirectories(serverDir.resolve("null/mw$test"));
        Files.createDirectories(serverDir.resolve("DIM-1/mw$test"));
        ledgerFile = serverDir.resolve("spawnmap-ledger.json");
        bridge = new FakeBridge(serverDir);
        channel = new FakeChannel();
        chat = new ArrayList<>();
        log = new ArrayList<>();
        clock = new AtomicLong(1_000_000_000L);
        session = newSession();
    }

    ClientSession newSession() {
        return new ClientSession(bridge, channel, ledgerFile,
                new ClientSession.Hooks(Runnable::run, Runnable::run, chat::add, log::add, clock::get));
    }

    // ------------------------------------------------------------------ helpers

    static RegionKey key(String dim, int layer, int rx, int rz) {
        return new RegionKey(dim, layer, rx, rz);
    }

    static RegionKey ow(int rx, int rz) {
        return key("minecraft:overworld", SURFACE, rx, rz);
    }

    static byte[] zip(int size, long seed) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        b[0] = 0x50; b[1] = 0x4B; b[2] = 3; b[3] = 4;
        int e = size - 22;
        b[e] = 0x50; b[e + 1] = 0x4B; b[e + 2] = 5; b[e + 3] = 6;
        return b;
    }

    static String sha(byte[] b) {
        return RegionAssemblerTest.sha(b);
    }

    static List<RegionPart> parts(RegionKey k, byte[] full) {
        return RegionAssemblerTest.parts(k, full, sha(full), Limits.MIN_PART_BYTES);
    }

    static RegionEntry entry(RegionKey k, byte[] full) {
        return new RegionEntry(k, sha(full), full.length);
    }

    Path fileOf(RegionKey k) {
        String folder = k.dimension().equals("minecraft:the_nether") ? "DIM-1" : "null";
        return XaeroPaths.regionFile(serverDir.resolve(folder).resolve("mw$test"), k);
    }

    List<Path> tmpFiles() throws IOException {
        try (Stream<Path> s = Files.walk(root)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".tmp")).toList();
        }
    }

    /** SpawnMap wrote this region earlier and the player explored it since: the player's own data. */
    void playerExploredAfterSpawnMap(RegionKey k) throws IOException {
        ClientLedger l = ClientLedger.load(ledgerFile);
        l.record(l.relativePath(fileOf(k)), sha("written by SpawnMap earlier".getBytes(StandardCharsets.UTF_8)));
        l.save();
        Files.write(fileOf(k), "explored by the player".getBytes(StandardCharsets.UTF_8));
    }

    void deliver(RegionKey k, byte[] full) {
        for (RegionPart p : parts(k, full)) {
            session.onPart(p);
        }
    }

    // ------------------------------------------------------------------ brief tests

    @Test
    void inertWithoutXaero() {
        bridge.available = false;
        RegionKey k = ow(0, 0);
        byte[] z = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(k, z))));
        session.onHello(new Hello(1, List.of(entry(k, z))));
        assertTrue(channel.sent.isEmpty());
        assertEquals(1, log.size(), log.toString());
        assertEquals(0, bridge.mwDirCalls);
        deliver(k, z);
        assertFalse(Files.exists(fileOf(k)));
        assertFalse(Files.exists(ledgerFile));
    }

    @Test
    void helloSendsOneRequestWithExactlyTheWantedKeys() throws IOException {
        RegionKey missing = ow(0, 0);
        RegionKey playerOwned = ow(1, 0);
        playerExploredAfterSpawnMap(playerOwned);
        session.onHello(new Hello(1, List.of(entry(missing, zip(40_000, 1)), entry(playerOwned, zip(40_000, 2)))));
        assertEquals(1, channel.sent.size());
        assertEquals(List.of(missing), channel.sent.get(0).wanted());
        assertEquals(Limits.PROTOCOL_VERSION, channel.sent.get(0).protocolVersion());
    }

    @Test
    void allPartsArriveFilesExistLedgerHoldsShasAndReloadCalled() throws IOException {
        RegionKey a = ow(0, 0);
        RegionKey b = key("minecraft:the_nether", 3, -1, 2);
        byte[] za = zip(40_000, 1);
        byte[] zb = zip(20_000, 2);
        session.onHello(new Hello(1, List.of(entry(a, za), entry(b, zb))));
        assertEquals(List.of(a, b), channel.sent.get(0).wanted());
        deliver(a, za);
        deliver(b, zb);
        session.onDone(new Done(2, 0));

        assertArrayEquals(za, Files.readAllBytes(fileOf(a)));
        assertArrayEquals(zb, Files.readAllBytes(fileOf(b)));
        assertTrue(fileOf(b).toString().replace('\\', '/').endsWith("DIM-1/mw$test/caves/3/-1_2.zip"));
        ClientLedger ledger = ClientLedger.load(ledgerFile);
        assertEquals(Optional.of(sha(za)), ledger.writtenSha("null/mw$test/0_0.zip"));
        assertEquals(Optional.of(sha(zb)), ledger.writtenSha("DIM-1/mw$test/caves/3/-1_2.zip"));
        assertEquals(List.of("null/" + SURFACE + "/0_0", "DIM-1/3/-1_2"), bridge.reloads);
        assertTrue(chat.isEmpty());
        assertTrue(tmpFiles().isEmpty());
    }

    @Test
    void failedReloadGivesExactlyOneGermanHintPerSession() {
        bridge.reloadResult = false;
        RegionKey a = ow(0, 0);
        RegionKey b = ow(0, 1);
        byte[] za = zip(40_000, 1);
        byte[] zb = zip(40_000, 2);
        session.onHello(new Hello(1, List.of(entry(a, za), entry(b, zb))));
        deliver(a, za);
        deliver(b, zb);
        session.onDone(new Done(2, 0));
        assertEquals(2, bridge.reloads.size());
        assertEquals(List.of(HINT), chat);

        // a new connection is a new session and may show the hint again
        session.onDisconnect();
        channel.sent.clear();
        session = newSession();
        RegionKey c = ow(5, 5);
        byte[] zc = zip(30_000, 3);
        session.onHello(new Hello(1, List.of(entry(c, zc))));
        deliver(c, zc);
        assertEquals(List.of(HINT, HINT), chat);
    }

    @Test
    void hintIsShownIffSomeReloadFailed() {
        // all reloads succeed (or were queued): no hint
        RegionKey a = ow(0, 0);
        RegionKey b = ow(0, 1);
        byte[] za = zip(40_000, 1);
        byte[] zb = zip(40_000, 2);
        session.onHello(new Hello(1, List.of(entry(a, za), entry(b, zb))));
        deliver(a, za);
        assertTrue(chat.isEmpty());
        // only the second reload fails: exactly one hint
        bridge.reloadResult = false;
        deliver(b, zb);
        assertEquals(List.of(HINT), chat);
    }

    @Test
    void lateReloadFailureShowsTheHintOnceAndNotAfterDisconnect() {
        session.onReloadFailed();
        session.onReloadFailed();
        bridge.reloadResult = false;
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        deliver(a, za);
        assertEquals(List.of(HINT), chat);

        session.onDisconnect();
        session = newSession();
        session.onDisconnect();
        session.onReloadFailed();
        assertEquals(List.of(HINT), chat, "a closed session shows nothing");
    }

    @Test
    void disconnectMidTransferLeavesNoFileAndNoTmp() throws IOException {
        RegionKey a = ow(0, 0);
        byte[] za = zip(60_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        List<RegionPart> ps = parts(a, za);
        assertTrue(ps.size() > 2);
        session.onPart(ps.get(0));
        session.onPart(ps.get(1));
        session.onDisconnect();
        for (RegionPart p : ps.subList(2, ps.size())) {
            session.onPart(p);
        }
        session.onDone(new Done(1, 0));
        assertFalse(Files.exists(fileOf(a)));
        assertTrue(tmpFiles().isEmpty());
        assertTrue(bridge.reloads.isEmpty());
        assertEquals(1, channel.sent.size());
        assertTrue(session.requestManualSync().contains("nicht verbunden"));
        assertEquals(1, channel.sent.size());
    }

    @Test
    void helloWithOtherProtocolVersionIsIgnoredWithOneLogLine() {
        RegionKey a = ow(0, 0);
        session.onHello(new Hello(2, List.of(entry(a, zip(40_000, 1)))));
        assertTrue(channel.sent.isEmpty());
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("2"), log.get(0));
        assertEquals(0, bridge.mwDirCalls);
    }

    // ------------------------------------------------------------------ R13 and safety

    @Test
    void manualSyncRespectsHelloInFlightAndCooldown() throws IOException {
        assertTrue(session.requestManualSync().contains("kein"), "no hello yet");
        assertTrue(channel.sent.isEmpty());

        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        assertEquals(1, channel.sent.size());
        assertTrue(session.requestManualSync().contains("läuft"));
        assertEquals(1, channel.sent.size());

        deliver(a, za);
        session.onDone(new Done(1, 0));
        clock.addAndGet(100L * 1_000_000_000L);
        String msg = session.requestManualSync();
        assertTrue(msg.contains("200"), msg);
        assertEquals(1, channel.sent.size());

        clock.addAndGet(199L * 1_000_000_000L + 500_000_000L);
        msg = session.requestManualSync();
        assertTrue(msg.contains(" 1 "), msg);
        assertEquals(1, channel.sent.size());

        clock.addAndGet(500_000_000L);
        session.requestManualSync();
        // our own file, unchanged and equal to the offer: nothing to fetch, so no Request at all
        assertEquals(1, channel.sent.size());
        assertFalse(session.requestManualSync().contains("läuft"), "an empty sync leaves nothing in flight");
        assertEquals(1, channel.sent.size());

        Files.delete(fileOf(a));
        session.requestManualSync();
        assertEquals(2, channel.sent.size());
        assertEquals(List.of(a), channel.sent.get(1).wanted());
        assertTrue(session.requestManualSync().contains("läuft"));
        assertEquals(2, channel.sent.size());
    }

    @Test
    void emptyWantedSendsNoRequestAndALaterSyncIsTheFirstRequest() throws IOException {
        // the player explored the whole offered area already: nothing wanted, nothing sent
        RegionKey a = ow(0, 0);
        playerExploredAfterSpawnMap(a);
        session.onHello(new Hello(1, List.of(entry(a, zip(40_000, 1)))));
        assertTrue(channel.sent.isEmpty());
        assertTrue(log.stream().anyMatch(l -> l.contains("keine Anfrage gesendet")), log.toString());
        // no Done ever came, so no 300 s cooldown: a sync right away is allowed and stays empty
        assertEquals("SpawnMap: Synchronisierung angefordert.", session.requestManualSync());
        assertTrue(channel.sent.isEmpty());
    }

    @Test
    void netherNotVisitedThenVisitedSyncSendsExactlyOneRequestImmediately() throws IOException {
        java.util.Set<String> known = new java.util.HashSet<>(List.of("null"));
        XaeroBridge partial = new FakeBridge(serverDir) {
            @Override
            public Optional<Path> mwDir(String xaeroDimFolder) {
                return known.contains(xaeroDimFolder) ? super.mwDir(xaeroDimFolder) : Optional.empty();
            }
        };
        session = new ClientSession(partial, channel, ledgerFile,
                new ClientSession.Hooks(Runnable::run, Runnable::run, chat::add, log::add, clock::get));
        RegionKey a = ow(0, 0);
        RegionKey n = key("minecraft:the_nether", SURFACE, 0, 0);
        playerExploredAfterSpawnMap(a);
        session.onHello(new Hello(1, List.of(entry(a, zip(40_000, 1)), entry(n, zip(40_000, 2)))));
        assertTrue(channel.sent.isEmpty(), "only the overworld resolves and the player owns it");
        assertEquals(1, log.stream().filter(l -> l.contains("minecraft:the_nether")
                && l.contains("noch nicht besucht")).count(), log.toString());

        // still not visited: a second sync logs nothing new for the nether
        session.requestManualSync();
        assertTrue(channel.sent.isEmpty());
        assertEquals(1, log.stream().filter(l -> l.contains("noch nicht besucht")).count(), log.toString());

        // the player enters the nether, Xaero creates DIM-1; no time passes
        known.add("DIM-1");
        assertEquals("SpawnMap: Synchronisierung angefordert.", session.requestManualSync());
        assertEquals(1, channel.sent.size());
        assertEquals(List.of(n), channel.sent.get(0).wanted());
        assertTrue(session.requestManualSync().contains("läuft"));
        assertEquals(1, channel.sent.size());
    }

    @Test
    void manualSyncRefetchesARegionThePlayerDeleted() throws IOException {
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        deliver(a, za);
        session.onDone(new Done(1, 0));
        Files.delete(fileOf(a));
        clock.addAndGet(300L * 1_000_000_000L);
        session.requestManualSync();
        assertEquals(List.of(a), channel.sent.get(1).wanted());
    }

    @Test
    void secondHelloWhileInFlightSendsNothing() {
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        session.onHello(new Hello(1, List.of(entry(a, za))));
        assertEquals(1, channel.sent.size());
    }

    @Test
    void secondHelloAfterDoneRequestsAtOnceDespiteTheCooldown() {
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        session.onDone(new Done(0, 1));
        assertTrue(session.requestManualSync().contains("warten"), "manual sync still has the cooldown");
        assertEquals(1, channel.sent.size());
        session.onHello(new Hello(1, List.of(entry(a, za))));
        assertEquals(2, channel.sent.size());
        assertEquals(List.of(a), channel.sent.get(1).wanted());
    }

    @Test
    void newHelloAfterRegenerationFetchesOnlyChangedRegions() {
        RegionKey a = ow(0, 0);
        RegionKey b = ow(1, 0);
        byte[] za = zip(40_000, 1);
        byte[] zb = zip(40_000, 2);
        session.onHello(new Hello(1, List.of(entry(a, za), entry(b, zb))));
        deliver(a, za);
        deliver(b, zb);
        session.onDone(new Done(2, 0));
        byte[] zb2 = zip(40_000, 3);
        RegionKey c = ow(2, 0);
        byte[] zc = zip(40_000, 4);
        session.onHello(new Hello(1, List.of(entry(a, za), entry(b, zb2), entry(c, zc))));
        assertEquals(2, channel.sent.size());
        assertEquals(java.util.Set.of(b, c), java.util.Set.copyOf(channel.sent.get(1).wanted()));
    }

    @Test
    void requestIsCappedToTheLargestPrefixThatFitsAndLoggedOnce() {
        List<RegionEntry> offer = new ArrayList<>();
        byte[] z = zip(30_000, 1);
        String s = sha(z);
        for (int i = 0; i < Limits.MAX_REGIONS; i++) {
            offer.add(new RegionEntry(ow(i % 64, i / 64), s, z.length));
        }
        session.onHello(new Hello(1, offer));
        Request r = channel.sent.get(0);
        int size = ProtocolCodec.encode(r).length;
        assertTrue(size <= ClientSession.MAX_REQUEST_BYTES, "size " + size);
        int perKey = 2 + "minecraft:overworld".length() + 12;
        assertTrue(size + perKey > ClientSession.MAX_REQUEST_BYTES, "largest prefix");
        assertEquals(offer.subList(0, r.wanted().size()).stream().map(RegionEntry::key).toList(), r.wanted());
        assertEquals(1, log.stream().filter(l -> l.contains("gekürzt")).count(), log.toString());
    }

    @Test
    void partsForKeysThatWereNotRequestedAreIgnored() {
        RegionKey a = ow(0, 0);
        RegionKey other = ow(7, 7);
        byte[] za = zip(40_000, 1);
        byte[] zo = zip(40_000, 2);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        deliver(other, zo);
        assertFalse(Files.exists(fileOf(other)));
        // right key, wrong content (sha differs from the offer)
        deliver(a, zo);
        assertFalse(Files.exists(fileOf(a)));
        deliver(a, za);
        assertTrue(Files.exists(fileOf(a)));
    }

    @Test
    void partsBeforeAnyRequestAreIgnored() {
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        deliver(a, za);
        assertFalse(Files.exists(fileOf(a)));
    }

    @Test
    void fileCreatedByThePlayerDuringTransferIsReplacedByTheSnapshotOnce() throws IOException {
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        Files.write(fileOf(a), "player explored meanwhile".getBytes(StandardCharsets.UTF_8));
        deliver(a, za);
        session.onDone(new Done(1, 0));
        assertArrayEquals(za, Files.readAllBytes(fileOf(a)));
        assertEquals(Optional.of(sha(za)), ClientLedger.load(ledgerFile).writtenSha("null/mw$test/0_0.zip"));
        assertEquals(1, bridge.reloads.size());
        assertTrue(tmpFiles().isEmpty());
    }

    @Test
    void explorationFromBeforeSpawnMapIsReplacedOnceAndLaterExplorationIsKept() throws IOException {
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        Files.write(fileOf(a), "explored before SpawnMap was installed".getBytes(StandardCharsets.UTF_8));
        session.onHello(new Hello(1, List.of(entry(a, za))));
        assertEquals(List.of(a), channel.sent.get(0).wanted());
        deliver(a, za);
        session.onDone(new Done(1, 0));
        assertArrayEquals(za, Files.readAllBytes(fileOf(a)));

        // the player explores the region afterwards; a new offer (regenerated server map) must not replace it
        byte[] theirs = "explored after the snapshot".getBytes(StandardCharsets.UTF_8);
        Files.write(fileOf(a), theirs);
        session.onHello(new Hello(1, List.of(entry(a, zip(40_000, 2)))));
        assertEquals(1, channel.sent.size());
        assertArrayEquals(theirs, Files.readAllBytes(fileOf(a)));
    }

    @Test
    void ourOwnUnchangedFileIsUpdated() throws IOException {
        RegionKey a = ow(0, 0);
        byte[] old = zip(40_000, 1);
        byte[] fresh = zip(40_000, 2);
        Files.write(fileOf(a), old);
        ClientLedger l = ClientLedger.load(ledgerFile);
        l.record("null/mw$test/0_0.zip", sha(old));
        l.save();
        session = newSession();
        session.onHello(new Hello(1, List.of(entry(a, fresh))));
        assertEquals(List.of(a), channel.sent.get(0).wanted());
        deliver(a, fresh);
        session.onDone(new Done(1, 0));
        assertArrayEquals(fresh, Files.readAllBytes(fileOf(a)));
        assertEquals(Optional.of(sha(fresh)), ClientLedger.load(ledgerFile).writtenSha("null/mw$test/0_0.zip"));
    }

    @Test
    void mwDirOutsideTheLedgerDirectoryIsNeverWritten() throws IOException {
        Path outside = root.resolve("elsewhere");
        Files.createDirectories(outside);
        XaeroBridge evil = new FakeBridge(serverDir) {
            @Override
            public Optional<Path> mwDir(String xaeroDimFolder) {
                return Optional.of(outside);
            }
        };
        session = new ClientSession(evil, channel, ledgerFile,
                new ClientSession.Hooks(Runnable::run, Runnable::run, chat::add, log::add, clock::get));
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        assertTrue(channel.sent.isEmpty(), "nothing wanted, so no Request");
        deliver(a, za);
        try (Stream<Path> s = Files.list(outside)) {
            assertEquals(0, s.count());
        }
    }

    @Test
    void unknownDimensionWithoutMwDirIsSkipped() {
        XaeroBridge partial = new FakeBridge(serverDir) {
            @Override
            public Optional<Path> mwDir(String xaeroDimFolder) {
                return xaeroDimFolder.equals("null") ? super.mwDir(xaeroDimFolder) : Optional.empty();
            }
        };
        session = new ClientSession(partial, channel, ledgerFile,
                new ClientSession.Hooks(Runnable::run, Runnable::run, chat::add, log::add, clock::get));
        RegionKey a = ow(0, 0);
        RegionKey n = key("minecraft:the_nether", SURFACE, 0, 0);
        session.onHello(new Hello(1, List.of(entry(a, zip(40_000, 1)), entry(n, zip(40_000, 2)))));
        assertEquals(List.of(a), channel.sent.get(0).wanted());
        assertEquals(1, log.stream().filter(l -> l.contains("minecraft:the_nether")
                && l.contains("noch nicht besucht")).count(), log.toString());
    }

    @Test
    void symlinkAtTargetIsNotFollowed() throws IOException {
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        Path victim = root.resolve("victim.txt");
        Files.write(victim, "keep me".getBytes(StandardCharsets.UTF_8));
        session.onHello(new Hello(1, List.of(entry(a, za))));
        try {
            Files.createSymbolicLink(fileOf(a), victim);
        } catch (IOException | UnsupportedOperationException e) {
            org.junit.jupiter.api.Assumptions.abort("symlinks not permitted here: " + e);
        }
        deliver(a, za);
        assertEquals("keep me", Files.readString(victim));
        assertTrue(Files.isSymbolicLink(fileOf(a)));
    }

    @Test
    void ioAndMainExecutorsAreUsedForTheirWork() {
        List<Runnable> io = new ArrayList<>();
        List<Runnable> main = new ArrayList<>();
        session = new ClientSession(bridge, channel, ledgerFile,
                new ClientSession.Hooks(io::add, main::add, chat::add, log::add, clock::get));
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        assertTrue(channel.sent.isEmpty(), "wanted is computed on the IO executor");
        run(io);
        assertTrue(channel.sent.isEmpty(), "send happens on the client thread");
        run(main);
        assertEquals(1, channel.sent.size());
        deliver(a, za);
        assertFalse(Files.exists(fileOf(a)));
        run(io);
        assertTrue(Files.exists(fileOf(a)));
        assertTrue(bridge.reloads.isEmpty(), "reload happens on the client thread");
        run(main);
        assertEquals(1, bridge.reloads.size());
    }

    @Test
    void disconnectBeforeQueuedIoRunsDiscardsIt() throws IOException {
        List<Runnable> io = new ArrayList<>();
        session = new ClientSession(bridge, channel, ledgerFile,
                new ClientSession.Hooks(io::add, Runnable::run, chat::add, log::add, clock::get));
        RegionKey a = ow(0, 0);
        byte[] za = zip(40_000, 1);
        session.onHello(new Hello(1, List.of(entry(a, za))));
        run(io);
        deliver(a, za);
        session.onDisconnect();
        run(io);
        assertFalse(Files.exists(fileOf(a)));
        assertTrue(tmpFiles().isEmpty());
    }

    static void run(List<Runnable> queue) {
        while (!queue.isEmpty()) {
            List<Runnable> batch = new ArrayList<>(queue);
            queue.clear();
            batch.forEach(Runnable::run);
        }
    }
}
