package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

public class EmbyClientGetItemTest {
    @Test
    void getItemShouldFallbackToUserEndpointWhenGlobalNotFound() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/Items/abc", exchange -> {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            server.createContext("/Users/u1/Items/abc", exchange -> {
                byte[] body = """
                        {"Id":"abc","Name":"Demo","Type":"Movie","Path":"/mnt/demo.mkv"}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();

            int port = server.getAddress().getPort();
            String serverUrl = "http://127.0.0.1:" + port;
            EmbyClient client = new EmbyClient(new ObjectMapper());

            JsonNode node = client.getItem(serverUrl, "k", "u1", "abc", "Path");
            Assertions.assertEquals("abc", node.get("Id").asText());
            Assertions.assertEquals("/mnt/demo.mkv", node.get("Path").asText());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void remoteSearchShouldIncludeProviderFieldsAndSurfaceServerErrorBody() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/Items/RemoteSearch/Movie", exchange -> {
                String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                Assertions.assertTrue(reqBody.contains("\"SearchInfo\""));
                Assertions.assertTrue(reqBody.contains("\"Name\""));
                byte[] body = "provider failed".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(500, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();

            int port = server.getAddress().getPort();
            String serverUrl = "http://127.0.0.1:" + port;
            EmbyClient client = new EmbyClient(new ObjectMapper());

            RuntimeException ex = Assertions.assertThrows(RuntimeException.class,
                    () -> client.remoteSearch(serverUrl, "k", "Movie", "demo", "abc"));
            Assertions.assertTrue(ex.getMessage().contains("provider failed"));
            Assertions.assertTrue(ex.getMessage().contains("/Items/RemoteSearch/Movie"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void remoteSearchShouldFallbackWhenServerNullRefWithItemId() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/Items/RemoteSearch/Movie", exchange -> {
                String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (reqBody.contains("\"ItemId\"")) {
                    byte[] body = "Object reference not set to an instance of an object.".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(500, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                    return;
                }
                byte[] body = """
                        [{"Name":"Demo","ProviderIds":{"Tmdb":"1"}}]
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();

            int port = server.getAddress().getPort();
            String serverUrl = "http://127.0.0.1:" + port;
            EmbyClient client = new EmbyClient(new ObjectMapper());

            var results = client.remoteSearch(serverUrl, "k", "Movie", "demo", "abc");
            Assertions.assertEquals(1, results.size());
            Assertions.assertEquals("Demo", results.get(0).get("Name").asText());
        } finally {
            server.stop(0);
        }
    }
}
