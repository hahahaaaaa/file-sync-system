package com.synccloud.filesync.dto;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OfflineUrlSubmitResponse {

    private boolean state;

    private String message;

    private JsonNode rawResponse;

    private int submittedCount;

    private int cachedCount;

    private List<Long> cachedIds;
}
