package com.synccloud.filesync.backup;

import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.storage.StorageAccount;
import com.synccloud.filesync.storage.StorageClientFactory;
import com.synccloud.filesync.storage.StorageListResult;
import com.synccloud.filesync.storage.StorageObject;
import com.synccloud.filesync.storage.StorageProvider;
import com.synccloud.filesync.storage.StorageProviderClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 备份保留策略（D6 / NFR-19）：按份数滚动保留最近 N 份，超出自动删除最旧的远端备份包。
 *
 * <p>删除失败只记 warning，不回滚本次上传；删除范围仅限本系统生成的 .json 备份包。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BackupRetentionService {

    private final StorageClientFactory clientFactory;
    private final BackupAccountResolver accountResolver;

    /**
     * @param retentionCount 保留份数；<=0 表示不清理（退化为只上传）
     * @return 实际删除的远端 key
     */
    public List<String> apply(BackupAccountRef ref, String prefix, int retentionCount, List<String> warnings) {
        if (retentionCount <= 0) {
            return List.of();
        }
        try {
            StorageProvider provider = accountResolver.providerOf(ref);
            StorageAccount account = accountResolver.resolve(ref);
            StorageProviderClient client = clientFactory.get(provider);

            List<StorageObject> packages = new ArrayList<>();
            String marker = null;
            for (int page = 0; page < 50; page++) {
                StorageListResult result = client.list(account, prefix, "/", marker, 200);
                if (result == null || result.getObjects() == null) {
                    break;
                }
                for (StorageObject object : result.getObjects()) {
                    if (object.getKey() != null && object.getKey().toLowerCase().endsWith(".json")) {
                        packages.add(object);
                    }
                }
                if (!result.isTruncated() || result.getNextMarker() == null || result.getNextMarker().isBlank()) {
                    break;
                }
                marker = result.getNextMarker();
            }

            packages.sort(Comparator.comparing(
                    (StorageObject o) -> o.getLastModified() == null ? LocalDateTime.MIN : o.getLastModified())
                    .reversed());
            if (packages.size() <= retentionCount) {
                return List.of();
            }
            List<String> expired = packages.subList(retentionCount, packages.size()).stream()
                    .map(StorageObject::getKey)
                    .toList();
            client.delete(account, expired);
            log.info("备份保留策略已清理远端包 provider={} prefix={} 删除={} 保留={}",
                    provider, prefix, expired.size(), retentionCount);
            return expired;
        } catch (BusinessException e) {
            warnings.add("远端保留清理失败: " + e.getMessage());
            return List.of();
        } catch (Exception e) {
            // 清理失败不影响本次备份结果，只在报告里提示
            warnings.add("远端保留清理失败: " + e.getMessage());
            log.warn("备份保留清理失败 ref={} prefix={}: {}", ref.encode(), prefix, e.getMessage());
            return List.of();
        }
    }
}
