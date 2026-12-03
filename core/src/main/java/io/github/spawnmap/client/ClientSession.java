package io.github.spawnmap.client;

import com.mapsyncer.util.DimensionPathMapping;
import io.github.spawnmap.protocol.Done;
import io.github.spawnmap.protocol.Hello;
import io.github.spawnmap.protocol.Limits;
import io.github.spawnmap.protocol.RegionEntry;
import io.github.spawnmap.protocol.RegionKey;
import io.github.spawnmap.protocol.RegionPart;
import io.github.spawnmap.protocol.Request;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client side of one connection: answers the server's Hello with one Request for what is missing, assembles the
 * parts, writes them into Xaero's map folder and asks Xaero to reload.
 *
 * <p>Threading: every public method runs on the client thread, and so does every {@link XaeroBridge} and
 * {@link ServerChannel} call. Disk work (want computation, assembly, writes, ledger) runs on {@link Hooks#io()}, which
 * must be a single thread; results come back through {@link Hooks#main()}. {@link #onDisconnect()} discards
 * everything still queued.
 *
 * <p>Request rules (server ruling R13): a Request goes out only after a Hello, never while one is in flight, and not
 * within {@link #RESYNC_COOLDOWN_NANOS} of the last Done. At most one Request per Hello or manual sync; it encodes to
 * at most {@link #MAX_REQUEST_BYTES}. If nothing is wanted, no Request is sent at all (the server's cooldown does not
 * start), so a later manual sync is still the first Request after the Hello.
 *
 * <p>An offered dimension for which Xaero has no map folder yet (never visited) is skipped; one log line per
 * dimension and session says so.
 *
 * <p>Safety: the server is untrusted. Only parts of requested keys with the offered SHA are taken. A region is
 * written only inside the real mw directory, via a temp file and a move, and only if the target is absent or is
 * byte-for-byte what SpawnMap wrote last (ledger). Symlinks are never followed.
 */
public final class ClientSession {
    public static final String RELOAD_HINT = "SpawnMap: Karte erscheint nach dem nächsten Join";
    /** Must match the serverbound cap of the spawnmap:request payload. */
    public static final int MAX_REQUEST_BYTES = 32000;
    public static final long RESYNC_COOLDOWN_NANOS = 300L * 1_000_000_000L;

    private static final Logger LOGGER = LoggerFactory.getLogger("SpawnMap");
    private static final int SAVE_EVERY = 32;
    private static final int REQUEST_HEADER_BYTES = 1 + 4 + 2;
    private static final int KEY_FIXED_BYTES = 2 + 12;

    /**
     * @param io     single-threaded executor for disk work
     * @param main   the client thread
     * @param chat   shows a line in the player's chat (client thread)
     * @param log    one log line
     * @param clock  monotonic nanoseconds
     */
    public record Hooks(Executor io, Executor main, Consumer<String> chat, Consumer<String> log, LongSupplier clock) {
        /** Everything inline on the calling thread; chat and log go to the logger. */
        public static Hooks direct() {
            return new Hooks(Runnable::run, Runnable::run, LOGGER::info, LOGGER::info, System::nanoTime);
        }
    }

    private record Target(Path mwDir, String xaeroFolder, String sha) {
    }

    private final XaeroBridge bridge;
    private final ServerChannel channel;
    private final Path ledgerFile;
    private final Hooks hooks;
    /** Bumped on disconnect; queued work from an older epoch is dropped. */
    private final AtomicInteger epoch = new AtomicInteger();
    private final AtomicBoolean truncationLogged = new AtomicBoolean();
    private final AtomicBoolean writeRefusalLogged = new AtomicBoolean();

    // client thread only
    private boolean closed;
    private boolean inertLogged;
    private boolean hintShown;
    private final Set<String> unvisitedLogged = new HashSet<>();
    private List<RegionEntry> offer;
    private boolean busy;
    private boolean sent;
    private boolean doneOnce;
    private long lastDoneNanos;
    private Map<RegionKey, Target> requested = Map.of();

    // IO thread only
    private final RegionAssembler assembler = new RegionAssembler();
    private ClientLedger ledger;
    private int unsaved;

    public ClientSession(XaeroBridge bridge, ServerChannel channel, Path ledgerFile) {
        this(bridge, channel, ledgerFile, Hooks.direct());
    }

    public ClientSession(XaeroBridge bridge, ServerChannel channel, Path ledgerFile, Hooks hooks) {
        this.bridge = bridge;
        this.channel = channel;
        this.ledgerFile = ledgerFile;
        this.hooks = hooks;
    }

    // ------------------------------------------------------------------ client thread

    public void onHello(Hello hello) {
        if (closed) {
            return;
        }
        if (!available()) {
            if (!inertLogged) {
                inertLogged = true;
                hooks.log().accept("[SpawnMap] Xaero's World Map fehlt oder passt nicht; SpawnMap bleibt auf diesem Client inaktiv.");
            }
            return;
        }
        if (hello.protocolVersion() != Limits.PROTOCOL_VERSION) {
            hooks.log().accept("[SpawnMap] Hello mit Protokollversion " + hello.protocolVersion() + " statt "
                    + Limits.PROTOCOL_VERSION + " ignoriert.");
            return;
        }
        offer = hello.regions();
        if (busy) {
            // The server only sends a new Hello when no delivery is running; this is the rare crossing case. The
            // new offer is kept for a later manual sync.
            hooks.log().accept("[SpawnMap] Hello erhalten, aber keine Anfrage jetzt: Es läuft bereits eine Übertragung.");
            return;
        }
        // Every Hello allows one Request on the server (R13), so the manual-sync cooldown does not apply to it.
        doneOnce = false;
        startRequest();
    }

    /** The /spawnmapclient sync command. Returns the German feedback line for the player. */
    public String requestManualSync() {
        if (closed) {
            return "SpawnMap: nicht verbunden.";
        }
        if (!available()) {
            return "SpawnMap: Xaero's World Map fehlt oder passt nicht; Synchronisierung nicht möglich.";
        }
        Optional<String> blocked = blockedReason();
        if (blocked.isPresent()) {
            return "SpawnMap: " + blocked.get();
        }
        startRequest();
        return "SpawnMap: Synchronisierung angefordert.";
    }

    public void onPart(RegionPart part) {
        if (closed || !sent) {
            return;
        }
        Target target = requested.get(part.key());
        if (target == null || !target.sha().equals(part.sha256Hex())) {
            return;
        }
        int e = epoch.get();
        hooks.io().execute(() -> {
            if (epoch.get() != e) {
                return;
            }
            Optional<byte[]> full = assembler.accept(part);
            if (full.isEmpty() || !write(target, part.key(), full.get())) {
                return;
            }
            hooks.main().execute(() -> {
                if (epoch.get() == e && !closed) {
                    reload(target.xaeroFolder(), part.key());
                }
            });
        });
    }

    public void onDone(Done done) {
        if (closed || !sent) {
            return;
        }
        sent = false;
        busy = false;
        doneOnce = true;
        lastDoneNanos = hooks.clock().getAsLong();
        requested = Map.of();
        hooks.log().accept("[SpawnMap] Lieferung beendet: " + done.sent() + " gesendet, " + done.failed()
                + " nicht verfügbar.");
        int e = epoch.get();
        hooks.io().execute(() -> {
            if (epoch.get() != e) {
                return;
            }
            assembler.reset();
            saveLedger();
        });
    }

    public void onDisconnect() {
        if (closed) {
            return;
        }
        closed = true;
        epoch.incrementAndGet();
        sent = false;
        busy = false;
        requested = Map.of();
        offer = null;
        hooks.io().execute(() -> {
            assembler.reset();
            saveLedger();
        });
    }

    private boolean available() {
        try {
            return bridge.available();
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private Optional<String> blockedReason() {
        if (offer == null) {
            return Optional.of("Der Server hat keine Karte angeboten.");
        }
        if (busy) {
            return Optional.of("Es läuft bereits eine Übertragung.");
        }
        if (doneOnce) {
            long left = RESYNC_COOLDOWN_NANOS - (hooks.clock().getAsLong() - lastDoneNanos);
            if (left > 0) {
                long secs = (left + 999_999_999L) / 1_000_000_000L;
                return Optional.of("Bitte noch " + secs + (secs == 1 ? " Sekunde" : " Sekunden") + " warten.");
            }
        }
        return Optional.empty();
    }

    /** Resolves the map folders here (Xaero is only called on the client thread), then computes on IO and sends. */
    private void startRequest() {
        busy = true;
        List<RegionEntry> offered = offer;
        Map<String, Target> dims = new HashMap<>();
        for (RegionEntry entry : offered) {
            String dim = entry.key().dimension();
            if (!dims.containsKey(dim)) {
                dims.put(dim, resolveDimension(dim));
            }
        }
        int e = epoch.get();
        hooks.io().execute(() -> {
            if (epoch.get() != e) {
                return;
            }
            List<RegionKey> wanted;
            try {
                wanted = computeWanted(offered, dims);
            } catch (RuntimeException ex) {
                LOGGER.warn("[SpawnMap] Could not compute wanted regions", ex);
                hooks.main().execute(() -> {
                    if (epoch.get() == e) {
                        busy = false;
                    }
                });
                return;
            }
            hooks.main().execute(() -> send(e, offered, dims, wanted));
        });
    }

    private Target resolveDimension(String dim) {
        try {
            String folder = DimensionPathMapping.getInstance().toXaeroDimension(dim);
            if (!DimensionPathMapping.isSafeXaeroFolder(folder)) {
                return null;
            }
            Optional<Path> mw = bridge.mwDir(folder);
            if (mw.isEmpty()) {
                if (unvisitedLogged.add(dim)) {
                    hooks.log().accept("[SpawnMap] Dimension " + dim + " noch nicht besucht – Karte kommt nach"
                            + " Besuch + Neubeitritt (oder /spawnmapclient sync, sobald erlaubt).");
                }
                return null;
            }
            return new Target(mw.get(), folder, null);
        } catch (RuntimeException | LinkageError ex) {
            return null;
        }
    }

    private void send(int e, List<RegionEntry> offered, Map<String, Target> dims, List<RegionKey> wanted) {
        if (epoch.get() != e || closed) {
            return;
        }
        if (wanted.isEmpty()) {
            // Nothing to fetch: send nothing, so the server's 300 s cooldown does not start and a later sync (for
            // example after the first visit to the Nether) is still the first Request after this Hello.
            busy = false;
            sent = false;
            requested = Map.of();
            hooks.log().accept("[SpawnMap] Nichts anzufordern; keine Anfrage gesendet.");
            return;
        }
        Map<RegionKey, Target> req = new HashMap<>();
        for (RegionEntry entry : offered) {
            Target dim = dims.get(entry.key().dimension());
            if (dim != null && !req.containsKey(entry.key())) {
                req.put(entry.key(), new Target(dim.mwDir(), dim.xaeroFolder(), entry.sha256Hex()));
            }
        }
        req.keySet().retainAll(Set.copyOf(wanted));
        requested = req;
        sent = true;
        try {
            channel.send(new Request(Limits.PROTOCOL_VERSION, wanted));
        } catch (RuntimeException ex) {
            // Unknown whether it reached the server: stay "in flight" so no second Request can break R13.
            LOGGER.warn("[SpawnMap] Could not send request", ex);
        }
    }

    private void reload(String xaeroFolder, RegionKey key) {
        boolean ok;
        try {
            ok = bridge.reloadRegion(xaeroFolder, key.layer(), key.rx(), key.rz());
        } catch (RuntimeException | LinkageError ex) {
            ok = false;
        }
        if (!ok) {
            onReloadFailed();
        }
    }

    /**
     * A reload failed after {@link XaeroBridge#reloadRegion} had already returned (for example a queued load that
     * Xaero could not create). Shows the German hint once per session, like a false return.
     */
    public void onReloadFailed() {
        if (closed || hintShown) {
            return;
        }
        hintShown = true;
        hooks.chat().accept(RELOAD_HINT);
    }

    // ------------------------------------------------------------------ IO thread

    private ClientLedger ledger() {
        if (ledger == null) {
            ledger = ClientLedger.load(ledgerFile);
        }
        return ledger;
    }

    private List<RegionKey> computeWanted(List<RegionEntry> offered, Map<String, Target> dims) {
        Map<String, List<RegionEntry>> byDim = new LinkedHashMap<>();
        for (RegionEntry entry : offered) {
            if (dims.get(entry.key().dimension()) != null) {
                byDim.computeIfAbsent(entry.key().dimension(), d -> new ArrayList<>()).add(entry);
            }
        }
        Set<RegionKey> ok = new LinkedHashSet<>();
        for (Map.Entry<String, List<RegionEntry>> d : byDim.entrySet()) {
            ok.addAll(WantPolicy.wanted(d.getValue(), dims.get(d.getKey()).mwDir(), ledger()));
        }
        // offer order, no duplicates, capped to what fits into one serverbound payload
        Set<RegionKey> ordered = new LinkedHashSet<>();
        for (RegionEntry entry : offered) {
            if (ok.contains(entry.key())) {
                ordered.add(entry.key());
            }
        }
        List<RegionKey> out = new ArrayList<>();
        int size = REQUEST_HEADER_BYTES;
        for (RegionKey key : ordered) {
            int add = KEY_FIXED_BYTES + key.dimension().getBytes(StandardCharsets.US_ASCII).length;
            if (size + add > MAX_REQUEST_BYTES || out.size() >= Limits.MAX_REGIONS) {
                if (truncationLogged.compareAndSet(false, true)) {
                    hooks.log().accept("[SpawnMap] Anfrage gekürzt: " + out.size() + " von " + ordered.size()
                            + " Regionen passen in " + MAX_REQUEST_BYTES + " Bytes; den Rest holt /spawnmapclient sync"
                            + " frühestens 300 s nach dem Ende dieser Lieferung.");
                }
                break;
            }
            size += add;
            out.add(key);
        }
        return out;
    }

    /** Writes one verified region. Never follows symlinks, never leaves the real mw directory, never overwrites a
     * region the player changed after SpawnMap wrote it. */
    private boolean write(Target t, RegionKey key, byte[] data) {
        Path file;
        String rel;
        try {
            file = XaeroPaths.regionFile(t.mwDir(), key);
            rel = ledger().relativePath(file);
        } catch (IllegalArgumentException ex) {
            return refuse(key, "Pfad außerhalb des Kartenordners");
        }
        Path tmp = null;
        try {
            Path realMw = t.mwDir().toRealPath();
            Path lexMw = t.mwDir().toAbsolutePath().normalize();
            Path relDir = lexMw.relativize(file.toAbsolutePath().normalize().getParent());
            Path dir = realMw;
            for (Path seg : relDir) {
                String name = seg.toString();
                if (name.isEmpty()) {
                    continue;
                }
                Path next = dir.resolve(name);
                if (Files.isSymbolicLink(next)) {
                    return refuse(key, "Symlink im Pfad");
                }
                if (!Files.exists(next, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectory(next);
                } else if (!Files.isDirectory(next, LinkOption.NOFOLLOW_LINKS)) {
                    return refuse(key, "kein Verzeichnis im Pfad");
                }
                dir = next;
            }
            Path realDir = dir.toRealPath();
            if (!realDir.startsWith(realMw)) {
                return refuse(key, "Pfad außerhalb des Kartenordners");
            }
            Path target = realDir.resolve(file.getFileName().toString());
            if (Files.isSymbolicLink(target)) {
                return refuse(key, "Ziel ist ein Symlink");
            }
            boolean exists = Files.exists(target, LinkOption.NOFOLLOW_LINKS);
            if (exists) {
                if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
                    return refuse(key, "Ziel ist keine Datei");
                }
                // Never written by SpawnMap: the start snapshot replaces it once (see WantPolicy). Written by
                // SpawnMap and changed since: the player's own exploration, never overwritten.
                Optional<String> ours = ledger().writtenSha(rel);
                if (ours.isPresent() && !ours.equals(WantPolicy.fileSha(target))) {
                    return refuse(key, "Datei gehört dem Spieler");
                }
            }
            tmp = Files.createTempFile(realDir, file.getFileName() + ".", ".spawnmap.tmp");
            Files.write(tmp, data);
            if (exists) {
                try {
                    Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException ex) {
                    Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } else {
                // a rename that fails if the player's Xaero created the file meanwhile
                Files.move(tmp, target);
            }
            tmp = null;
            ledger().record(rel, t.sha());
            if (++unsaved >= SAVE_EVERY) {
                saveLedger();
            }
            return true;
        } catch (FileAlreadyExistsException ex) {
            return refuse(key, "Datei entstand während des Schreibens");
        } catch (IOException | RuntimeException ex) {
            LOGGER.warn("[SpawnMap] Could not write region {}", key, ex);
            return false;
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // best effort
                }
            }
        }
    }

    private boolean refuse(RegionKey key, String why) {
        if (writeRefusalLogged.compareAndSet(false, true)) {
            hooks.log().accept("[SpawnMap] Region " + key + " nicht geschrieben: " + why + " (weitere nur im Debug-Log).");
        } else {
            LOGGER.debug("[SpawnMap] Region {} not written: {}", key, why);
        }
        return false;
    }

    private void saveLedger() {
        if (unsaved == 0 || ledger == null) {
            return;
        }
        try {
            ledger.save();
            unsaved = 0;
        } catch (IOException ex) {
            LOGGER.warn("[SpawnMap] Could not save {}", ledgerFile, ex);
        }
    }
}
