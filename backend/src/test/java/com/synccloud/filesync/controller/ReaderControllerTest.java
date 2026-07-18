package com.synccloud.filesync.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.ReaderConnectionConfig;
import com.synccloud.filesync.repository.ReaderSyncStateRepository;
import com.synccloud.filesync.service.ReaderConfigService;
import com.synccloud.filesync.service.ReaderSyncService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReaderControllerTest {

    private final ReaderConfigService configService = mock(ReaderConfigService.class);
    private final ReaderSyncStateRepository syncStateRepository = mock(ReaderSyncStateRepository.class);
    private final ReaderSyncService syncService = mock(ReaderSyncService.class);

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void testConnectionShouldFailWhenReaderApiFails() throws Exception {
        startServer("{\"isSuccess\":false,\"data\":[]}");
        when(configService.getConfig()).thenReturn(Optional.of(config()));

        ReaderController controller = createController();

        ApiResponse<String> response = controller.testConnection();

        assertFalse(response.isSuccess());
        assertTrue(response.getMessage().contains("Reader API 返回失败"));
        verify(configService).updateTestResult(false, "Reader API 返回失败");
    }

    @Test
    void testConnectionShouldSucceedWhenReaderApiSucceeds() throws Exception {
        startServer("{\"isSuccess\":true,\"data\":[]}");
        when(configService.getConfig()).thenReturn(Optional.of(config()));

        ReaderController controller = createController();

        ApiResponse<String> response = controller.testConnection();

        assertTrue(response.isSuccess());
        verify(configService).updateTestResult(true, "连接测试成功");
    }

    @Test
    void readerErrorMessageShouldFallbackWhenExceptionMessageIsBlank() {
        assertTrue(ReaderController.readerErrorMessage(new RuntimeException()).contains("Reader 服务不可达"));
    }

    private ReaderController createController() {
        return new ReaderController(configService, syncStateRepository, syncService, new ObjectMapper());
    }

    private ReaderConnectionConfig config() {
        return ReaderConnectionConfig.builder()
                .readerBaseUrl("http://127.0.0.1:" + server.getAddress().getPort())
                .apiPrefix("/reader3")
                .authMode("NONE")
                .build();
    }

    private void startServer(String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/reader3/getBookSources", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }
}
