package dev.rtpie;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StatsTest {

    private final AtomicReference<String> received = new AtomicReference<>();
    private HttpServer website;
    private String url;

    @BeforeEach
    void start() throws IOException {
        website = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        url = "http://localhost:" + website.getAddress().getPort();
        website.createContext("/report", exchange -> {
            received.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        website.start();
    }

    @AfterEach
    void stop() {
        website.stop(0);
        MockBukkit.unmock();
    }

    private void file(String path, String text) {
        website.createContext(path, exchange -> {
            byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }

    @Test
    void sendsOnlyWhatTheReadmeSays() throws IOException {
        ServerMock server = MockBukkit.mock();
        server.addSimpleWorld("world");
        server.addPlayer("Alice");
        Stats stats = new Stats(MockBukkit.createMockPlugin("Example"), () -> true, () -> List.of("mysql"));

        assertEquals(204, Stats.send(url + "/report", stats.report()));
        JsonObject report = JsonParser.parseString(received.get()).getAsJsonObject();
        assertEquals(Set.of("server", "plugin", "version", "minecraft", "software", "java", "players", "uses"), report.keySet());
        assertEquals("Example", report.get("plugin").getAsString());
        assertEquals(1, report.get("players").getAsInt());
        assertEquals("[\"mysql\"]", report.get("uses").toString());
    }

    @Test
    void allPluginsOfAServerHaveTheSameId() {
        MockBukkit.mock().addSimpleWorld("world");
        String one = new Stats(MockBukkit.createMockPlugin("One"), () -> true, List::of).report();
        String two = new Stats(MockBukkit.createMockPlugin("Two"), () -> true, List::of).report();
        assertEquals(JsonParser.parseString(one).getAsJsonObject().get("server"), JsonParser.parseString(two).getAsJsonObject().get("server"));
    }

    @Test
    void sendsNothingWithoutASafeAddress() throws IOException {
        file("/good", "https://example.com/report\n");
        file("/empty", "");
        file("/open", "http://example.com/report");
        assertEquals("https://example.com/report", Stats.findAddress(url + "/good"));
        assertNull(Stats.findAddress(url + "/empty"));
        assertNull(Stats.findAddress(url + "/open"));
        assertThrows(IOException.class, () -> Stats.findAddress(url + "/missing"));
    }
}
