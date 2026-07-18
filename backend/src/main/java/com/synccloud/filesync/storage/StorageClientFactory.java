package com.synccloud.filesync.storage;

import com.synccloud.filesync.exception.BusinessException;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class StorageClientFactory {
    private final Map<StorageProvider, StorageProviderClient> clients = new EnumMap<>(StorageProvider.class);

    public StorageClientFactory(List<StorageProviderClient> clientList) {
        for (StorageProviderClient c : clientList) {
            clients.put(c.provider(), c);
        }
    }

    public StorageProviderClient get(StorageProvider provider) {
        StorageProviderClient client = clients.get(provider);
        if (client == null) {
            throw new BusinessException("不支持的存储类型: " + provider);
        }
        return client;
    }

    /**
     * 安全获取存储客户端，不存在时返回空 Optional
     */
    public Optional<StorageProviderClient> getOptional(StorageProvider provider) {
        return Optional.ofNullable(clients.get(provider));
    }

    /**
     * 检查是否支持该存储类型
     */
    public boolean isSupported(StorageProvider provider) {
        return clients.containsKey(provider);
    }

    /**
     * 获取所有支持的存储类型
     */
    public Set<StorageProvider> getSupportedProviders() {
        return Collections.unmodifiableSet(clients.keySet());
    }

    /**
     * 获取所有存储客户端实例
     */
    public List<StorageProviderClient> getAll() {
        return new ArrayList<>(clients.values());
    }
}

