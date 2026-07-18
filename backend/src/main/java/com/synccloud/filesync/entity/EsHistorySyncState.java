package com.synccloud.filesync.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "es_history_sync_state")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EsHistorySyncState {
    @Id
    private String source;

    private Long lastId;

    private LocalDateTime updatedAt;
}
