package io.github.spawnmap.server;

import static org.junit.jupiter.api.Assertions.*;

import io.github.spawnmap.area.Area;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerConfigTest {
    @TempDir Path dir;

    private ServerConfig loadText(String json) throws Exception {
        Path f = dir.resolve("c.json");
        Files.writeString(f, json, StandardCharsets.UTF_8);
        return ServerConfig.load(f);
    }

    private void assertInvalid(String json, String field) throws Exception {
        ConfigException e = assertThrows(ConfigException.class, () -> loadText(json));
        assertTrue(e.getMessage().contains(field), e.getMessage());
    }

    @Test
    void missingFileWritesDefaultsAndRoundTrips() {
        Path f = dir.resolve("sub/spawnmap-server.json");
        ServerConfig c = ServerConfig.load(f);
        assertTrue(Files.exists(f));
        assertEquals(c, ServerConfig.load(f));
        assertEquals(new Area(-1000, 1000, -1000, 1000), c.areas().get("minecraft:the_end"));
        assertEquals(Set.of("minecraft:overworld"), c.enabledByDefault());
        assertEquals(1, c.generationThreads());
        assertEquals(2048, c.delivery().globalKBps());
        assertEquals(512, c.delivery().perPlayerKBps());
        assertEquals(4, c.delivery().maxConcurrentPlayers());
        assertEquals(131072, c.delivery().partSizeBytes());
        assertEquals(10, c.joinDelaySeconds());
        assertTrue(c.sendFairPlayCodes());
    }

    @Test
    void emptyObjectGivesDefaults() throws Exception {
        assertEquals(ServerConfig.defaults(), loadText("{}"));
    }

    @Test
    void invalidGenerationThreads() throws Exception {
        assertInvalid("{\"generationThreads\":0}", "generationThreads");
        assertInvalid("{\"generationThreads\":5}", "generationThreads");
        assertInvalid("{\"generationThreads\":\"x\"}", "generationThreads");
        assertInvalid("{\"generationThreads\":1.5}", "generationThreads");
    }

    @Test
    void invalidJoinDelay() throws Exception {
        assertInvalid("{\"joinDelaySeconds\":-1}", "joinDelaySeconds");
        assertInvalid("{\"joinDelaySeconds\":301}", "joinDelaySeconds");
        assertEquals(0, loadText("{\"joinDelaySeconds\":0}").joinDelaySeconds());
        assertEquals(300, loadText("{\"joinDelaySeconds\":300}").joinDelaySeconds());
    }

    @Test
    void areaTooLarge() throws Exception {
        // 9x9 = 81 regions
        assertInvalid("{\"areas\":{\"minecraft:overworld\":{\"minX\":0,\"maxX\":4607,\"minZ\":0,\"maxZ\":4607}}}",
            "minecraft:overworld");
        // 8x8 = 64 regions is fine
        assertNotNull(loadText("{\"areas\":{\"minecraft:overworld\":{\"minX\":0,\"maxX\":4095,\"minZ\":0,\"maxZ\":4095}}}"));
    }

    @Test
    void invalidAreaValues() throws Exception {
        assertInvalid("{\"areas\":{\"minecraft:overworld\":{\"minX\":5,\"maxX\":1,\"minZ\":0,\"maxZ\":1}}}", "areas.minecraft:overworld");
        assertInvalid("{\"areas\":{\"minecraft:overworld\":{\"minX\":0,\"maxX\":99999999,\"minZ\":0,\"maxZ\":1}}}", "areas.minecraft:overworld");
        assertInvalid("{\"areas\":{\"minecraft:overworld\":{\"minX\":0,\"maxX\":1,\"minZ\":0}}}", "maxZ");
    }

    @Test
    void invalidDimensionKey() throws Exception {
        assertInvalid("{\"areas\":{\"../evil\":{\"minX\":0,\"maxX\":1,\"minZ\":0,\"maxZ\":1}}}", "areas");
    }

    @Test
    void unknownFieldsAtEveryLevel() throws Exception {
        assertInvalid("{\"bogus\":1}", "bogus");
        assertInvalid("{\"delivery\":{\"bogus\":1}}", "delivery.bogus");
        assertInvalid("{\"areas\":{\"minecraft:overworld\":{\"minX\":0,\"maxX\":1,\"minZ\":0,\"maxZ\":1,\"bogus\":2}}}", "bogus");
    }

    @Test
    void invalidDelivery() throws Exception {
        assertInvalid("{\"delivery\":{\"globalKBps\":1}}", "globalKBps");
        assertInvalid("{\"delivery\":{\"perPlayerKBps\":999999}}", "perPlayerKBps");
        assertInvalid("{\"delivery\":{\"maxConcurrentPlayers\":0}}", "maxConcurrentPlayers");
        assertInvalid("{\"delivery\":{\"partSizeBytes\":1}}", "partSizeBytes");
    }

    @Test
    void enabledByDefaultMustReferenceAreas() throws Exception {
        assertInvalid("{\"enabledByDefault\":[\"minecraft:foo\"]}", "enabledByDefault");
    }

    @Test
    void malformedJsonAndWrongTypes() throws Exception {
        assertThrows(ConfigException.class, () -> loadText("{not json"));
        assertThrows(ConfigException.class, () -> loadText("[]"));
        assertInvalid("{\"sendFairPlayCodes\":\"yes\"}", "sendFairPlayCodes");
        assertInvalid("{\"areas\":[]}", "areas");
    }

    @Test
    void hugeAreaIsRejectedWithoutMaterializingRegions() throws Exception {
        assertInvalid("{\"areas\":{\"minecraft:overworld\":{\"minX\":-30000000,\"maxX\":30000000,"
            + "\"minZ\":-30000000,\"maxZ\":30000000}}}", "areas.minecraft:overworld");
    }
}
