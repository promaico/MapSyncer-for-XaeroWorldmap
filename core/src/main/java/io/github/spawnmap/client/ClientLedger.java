package io.github.spawnmap.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.spawnmap.server.AtomicFiles;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Remembers the SHA-256 of every region file SpawnMap wrote last. Keys are paths relative to the ledger
 * file's directory, always '/'-separated.
 */
public final class ClientLedger {
    private static final Pattern SHA = Pattern.compile("[0-9a-f]{64}");
    private static final long MAX_FILE_BYTES = 16L * 1024 * 1024;

    private final Path file;
    private final Path baseDir;
    private final Map<String, String> written = new TreeMap<>();

    private ClientLedger(Path file) {
        this.file = file.toAbsolutePath().normalize();
        this.baseDir = this.file.getParent();
    }

    /** A missing file gives an empty ledger; a corrupt one is renamed to name.broken-epoch and replaced. */
    public static ClientLedger load(Path file) {
        ClientLedger ledger = new ClientLedger(file);
        if (!Files.isRegularFile(ledger.file)) {
            return ledger;
        }
        try {
            if (Files.size(ledger.file) > MAX_FILE_BYTES) {
                throw new IllegalStateException("ledger too large");
            }
            String text = new String(Files.readAllBytes(ledger.file), StandardCharsets.UTF_8);
            JsonObject entries = JsonParser.parseString(text).getAsJsonObject().getAsJsonObject("written");
            Map<String, String> parsed = new TreeMap<>();
            for (Map.Entry<String, com.google.gson.JsonElement> e : entries.entrySet()) {
                String sha = e.getValue().getAsString();
                parsed.put(normalize(e.getKey()), checkSha(sha));
            }
            ledger.written.putAll(parsed);
        } catch (Exception e) {
            ledger.written.clear();
            quarantine(ledger.file);
        }
        return ledger;
    }

    public synchronized Optional<String> writtenSha(String relativePath) {
        try {
            return Optional.ofNullable(written.get(normalize(relativePath)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public synchronized void record(String relativePath, String sha) {
        written.put(normalize(relativePath), checkSha(sha));
    }

    /** Ledger key for a file under the ledger's directory. Throws if the file is outside it. */
    public String relativePath(Path target) {
        Path abs = target.toAbsolutePath().normalize();
        if (!abs.startsWith(baseDir) || abs.equals(baseDir)) {
            throw new IllegalArgumentException("path outside ledger directory");
        }
        return normalize(baseDir.relativize(abs).toString());
    }

    public synchronized void save() throws IOException {
        JsonObject entries = new JsonObject();
        written.forEach(entries::addProperty);
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        root.add("written", entries);
        AtomicFiles.write(file, root.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String normalize(String rel) {
        if (rel == null) {
            throw new IllegalArgumentException("null path");
        }
        String n = rel.replace('\\', '/');
        if (n.isEmpty() || n.startsWith("/") || n.indexOf(':') >= 0 || n.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("invalid ledger path");
        }
        for (String seg : n.split("/", -1)) {
            if (seg.isEmpty() || seg.equals(".") || seg.equals("..")) {
                throw new IllegalArgumentException("invalid ledger path");
            }
        }
        return n;
    }

    private static String checkSha(String sha) {
        if (sha == null || !SHA.matcher(sha).matches()) {
            throw new IllegalArgumentException("invalid sha256");
        }
        return sha;
    }

    private static void quarantine(Path file) {
        Path broken = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
        try {
            Files.move(file, broken, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // best effort; the empty ledger replaces it on the next save
        }
    }
}
