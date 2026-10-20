package com.themcpguy.http;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The Origin check, as a browser would meet it. The server starts on a random port, so
 * the allowlists use the validator's wildcard-port form instead of the exact entries in
 * application.yml.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "mcp.allowed-origins=http://localhost:*",
        "mcp.allowed-hosts=localhost:*,127.0.0.1:*"})
class McpHttpOriginTest {

    private static final String INITIALIZE = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25",\
            "capabilities":{},"clientInfo":{"name":"origin-test","version":"1"}}}""";

    @LocalServerPort
    private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    @DisplayName("a request from a foreign origin is refused with 403 before any handler runs")
    void shouldRejectForeignOrigin() throws Exception {
        HttpResponse<String> response = initialize("https://evil.example");

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(response.headers().firstValue("Mcp-Session-Id")).isEmpty();
    }

    @Test
    @DisplayName("a request from an allowed origin opens a session")
    void shouldAcceptAllowedOrigin() throws Exception {
        HttpResponse<String> response = initialize("http://localhost:" + port);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Mcp-Session-Id")).isPresent();
        assertThat(response.body()).contains("\"serverInfo\":{\"name\":\"acme-http\"");
    }

    private HttpResponse<String> initialize(String origin) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("Origin", origin)
                .POST(HttpRequest.BodyPublishers.ofString(INITIALIZE))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
