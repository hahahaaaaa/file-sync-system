package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.storage.StorageClientFactory;
import com.synccloud.filesync.storage.StorageProviderClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrossProviderTransferService {
    private final CloudAccountService cloudAccountService;
    private final StorageClientFactory storageClientFactory;

    public void transfer(Long sourceAccountId, String sourceKey, Long destAccountId, String destKey) throws Exception {
        log.info("跨云传输开始: source=[accountId={}, key={}], dest=[accountId={}, key={}]",
                sourceAccountId, sourceKey, destAccountId, destKey);
        CloudAccount sourceAccount = cloudAccountService.getRequired(sourceAccountId);
        CloudAccount destAccount = cloudAccountService.getRequired(destAccountId);

        StorageProviderClient sourceClient = storageClientFactory.get(sourceAccount.getProvider());
        StorageProviderClient destClient = storageClientFactory.get(destAccount.getProvider());

        var headMeta = sourceClient.head(sourceAccount, sourceKey);
        long size = headMeta.getSize() != null ? headMeta.getSize() : -1L;
        try (var in = sourceClient.downloadStream(sourceAccount, sourceKey)) {
            destClient.uploadStream(destAccount, in, size, destKey);
        }
        log.info("跨云传输完成: size={}B, sourceKey={}, destKey={}", size, sourceKey, destKey);
    }
}

