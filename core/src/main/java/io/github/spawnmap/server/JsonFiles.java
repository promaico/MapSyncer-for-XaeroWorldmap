package io.github.spawnmap.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Shared helpers for state and manifest files. */
final class JsonFiles {
    private JsonFiles() {
    }

    static JsonObject parseObject(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    /** Renames a corrupt file to name.broken-epoch so it is never lost silently. Best effort. */
    static void quarantine(Path file) {
        Path broken = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
        try {
            Files.move(file, broken, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // nothing more we can do; caller falls back to defaults regardless
        }
    }
}
