package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.ClientHistoryRequest;
import com.synccloud.filesync.dto.ClientTransferProgressRequest;
import com.synccloud.filesync.entity.ClientDevice;
import com.synccloud.filesync.entity.ClientOperationHistory;
import com.synccloud.filesync.entity.ClientTransferProgress;
import com.synccloud.filesync.repository.ClientDeviceRepository;
import com.synccloud.filesync.repository.ClientOperationHistoryRepository;
import com.synccloud.filesync.repository.ClientTransferProgressRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientDeviceServiceTest {
    @Mock
    private ClientDeviceRepository clientDeviceRepository;
    @Mock
    private ClientOperationHistoryRepository historyRepository;
    @Mock
    private ClientTransferProgressRepository progressRepository;

    @Captor
    private ArgumentCaptor<ClientDevice> deviceCaptor;
    @Captor
    private ArgumentCaptor<ClientOperationHistory> historyCaptor;
    @Captor
    private ArgumentCaptor<ClientTransferProgress> progressCaptor;

    @Test
    void appendHistoryShouldCreateClientAndDefaultMissingFields() {
        ClientDeviceService service = createService();

        when(clientDeviceRepository.existsById("client-1")).thenReturn(false);
        when(clientDeviceRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(historyRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ClientHistoryRequest request = new ClientHistoryRequest();
        request.setTaskId(22L);
        request.setStatus("not-a-status");
        request.setOperationTime(1_710_000_000_000L);

        ClientOperationHistory saved = service.appendHistory("client-1", request);

        verify(clientDeviceRepository).save(deviceCaptor.capture());
        ClientDevice device = deviceCaptor.getValue();
        Assertions.assertEquals("client-1", device.getClientId());
        Assertions.assertEquals("client-1", device.getName());

        verify(historyRepository).save(historyCaptor.capture());
        ClientOperationHistory history = historyCaptor.getValue();
        Assertions.assertEquals("client-1", history.getClientId());
        Assertions.assertEquals("CLIENT", history.getSource());
        Assertions.assertEquals("UNKNOWN", history.getOperationType());
        Assertions.assertEquals(ClientOperationHistory.Status.SUCCESS, history.getStatus());
        Assertions.assertEquals(
                LocalDateTime.ofInstant(
                        java.time.Instant.ofEpochMilli(1_710_000_000_000L),
                        ZoneId.systemDefault()
                ),
                history.getOperationTime()
        );
        Assertions.assertSame(history, saved);
    }

    @Test
    void upsertProgressShouldCreateClientAndDefaultTransferFields() {
        ClientDeviceService service = createService();

        when(clientDeviceRepository.existsById("client-1")).thenReturn(false);
        when(clientDeviceRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(progressRepository.findById("transfer-1")).thenReturn(Optional.empty());
        when(progressRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ClientTransferProgressRequest request = new ClientTransferProgressRequest();
        request.setTransferId("transfer-1");
        request.setTaskId(88L);
        request.setCompletedAt(1_710_000_000_000L);

        ClientTransferProgress saved = service.upsertProgress("client-1", request);

        verify(clientDeviceRepository).save(deviceCaptor.capture());
        Assertions.assertEquals("client-1", deviceCaptor.getValue().getClientId());

        verify(progressRepository).save(progressCaptor.capture());
        ClientTransferProgress progress = progressCaptor.getValue();
        Assertions.assertEquals("transfer-1", progress.getTransferId());
        Assertions.assertEquals("client-1", progress.getClientId());
        Assertions.assertEquals("DOWNLOAD", progress.getTransferType());
        Assertions.assertEquals("RUNNING", progress.getStatus());
        Assertions.assertEquals(
                LocalDateTime.ofInstant(
                        java.time.Instant.ofEpochMilli(1_710_000_000_000L),
                        ZoneId.systemDefault()
                ),
                progress.getCompletedAt()
        );
        Assertions.assertSame(progress, saved);
    }

    @Test
    void listHistoryShouldReturnRepositoryResults() {
        ClientOperationHistory history = ClientOperationHistory.builder()
                .id(11L)
                .clientId("client-1")
                .operationType("UPLOAD")
                .build();
        when(historyRepository.findTop100ByClientIdOrderByOperationTimeDesc("client-1"))
                .thenReturn(List.of(history));

        List<ClientOperationHistory> result = createService().listHistory("client-1");

        Assertions.assertEquals(List.of(history), result);
    }

    @Test
    void listProgressShouldReturnRepositoryResults() {
        ClientTransferProgress progress = ClientTransferProgress.builder()
                .transferId("transfer-1")
                .clientId("client-1")
                .status("RUNNING")
                .build();
        when(progressRepository.findByClientIdOrderByUpdatedAtDesc("client-1"))
                .thenReturn(List.of(progress));

        List<ClientTransferProgress> result = createService().listProgress("client-1");

        Assertions.assertEquals(List.of(progress), result);
    }

    private ClientDeviceService createService() {
        return new ClientDeviceService(
                clientDeviceRepository,
                historyRepository,
                progressRepository,
                new ObjectMapper()
        );
    }
}
