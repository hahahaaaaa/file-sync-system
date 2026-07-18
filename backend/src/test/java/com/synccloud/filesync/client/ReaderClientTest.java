package com.synccloud.filesync.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReaderClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void testConnectionShouldReturnTrueWhenReaderApiSucceeds() throws Exception {
        startServer(200, "{\"isSuccess\":true,\"data\":[]}");

        ReaderClient client = client();

        assertTrue(client.testConnection());
    }

    @Test
    void testConnectionShouldReturnFalseWhenReaderApiFailsWithoutErrorMessage() throws Exception {
        startServer(200, "{\"isSuccess\":false,\"data\":[]}");

        ReaderClient client = client();

        assertFalse(client.testConnection());
    }

    @Test
    void testConnectionShouldReturnFalseWhenReaderReturnsHttpError() throws Exception {
        startServer(404, "Not Found");

        ReaderClient client = client();

        assertFalse(client.testConnection());
    }

    private ReaderClient client() {
        return new ReaderClient(
                "http://127.0.0.1:" + server.getAddress().getPort(),
                "/reader3",
                "NONE",
                null,
                null,
                null,
                new ObjectMapper()
        );
    }

    private void startServer(int statusCode, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/reader3/getBookSources", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(statusCode, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }
}
