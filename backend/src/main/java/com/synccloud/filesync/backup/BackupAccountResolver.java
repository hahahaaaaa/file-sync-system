package com.synccloud.filesync.backup;

import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CloudAccountRepository;
import com.synccloud.filesync.repository.OAuthTokenRepository;
import com.synccloud.filesync.storage.StorageAccount;
import com.synccloud.filesync.storage.StorageProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 备份目标账户解析：把「统一云账户下拉」的引用解析为存储层可用的 StorageAccount。
 *
 * <p>账号体系不合并、不建映射表：cloud_account 与 oauth_token 各按 provider 分流；
 * 每次远端操作都带完整引用，不依赖 OAuth 全局激活态，从而支持同一 provider 多账号并存。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BackupAccountResolver {

    private final CloudAccountRepository cloudAccountRepository;
    private final OAuthTokenRepository oauthTokenRepository;

    /** 所有可用（已启用 / 已授权）账户，供页面统一下拉。凭证一律不下发。 */
    public List<BackupAccountRef> listAllEnabled() {
        List<BackupAccountRef> items = new ArrayList<>();

        for (OAuthToken token : oauthTokenRepository.findAll()) {
            StorageProvider provider = token.getProvider();
            if (provider != StorageProvider.CLOUD115 && provider != StorageProvider.BAIDU_PAN) {
                continue;
            }
            if (token.getAccessToken() == null || token.getAccessToken().isBlank()) {
                continue;
            }
            if (isReauthRequired(token)) {
                continue;
            }
            if (provider == StorageProvider.CLOUD115 && !notBlank(token.getAccountId())) continue;
            String key = provider == StorageProvider.CLOUD115
                    ? token.getAccountId()
                    : String.valueOf(token.getId());
            String name = notBlank(token.getAccountName())
                    ? token.getAccountName()
                    : provider.name() + " #" + token.getId();
            items.add(new BackupAccountRef(BackupAccountRef.SOURCE_OAUTH, provider.name(), key,
                    name, Boolean.TRUE, mask(name)));
        }

        for (CloudAccount account : cloudAccountRepository.findAll()) {
            if (account.getProvider() == null || !Boolean.TRUE.equals(account.getEnabled())) {
                continue;
            }
            String name = notBlank(account.getName())
                    ? account.getName()
                    : account.getProvider().name() + " #" + account.getId();
            items.add(new BackupAccountRef(BackupAccountRef.SOURCE_CLOUD, account.getProvider().name(),
                    String.valueOf(account.getId()), name, Boolean.TRUE,
                    mask(target(account))));
        }

        items.sort(Comparator
                .comparing(BackupAccountRef::source)
                .thenComparing(BackupAccountRef::provider, Comparator.nullsLast(String::compareTo))
                .thenComparing(BackupAccountRef::displayName, Comparator.nullsLast(String::compareTo)));
        return items;
    }

    /** 解析账户引用为存储层账户；解析失败直接报错，绝不静默回退到全局激活账号。 */
    public StorageAccount resolve(BackupAccountRef ref) {
        String encoded = ref.encode();
        if (BackupAccountRef.SOURCE_CLOUD.equals(ref.source())) {
            Long id = parseId(ref.accountRef());
            CloudAccount account = cloudAccountRepository.findById(id)
                    .orElseThrow(() -> new BusinessException("云账户不存在: " + encoded));
            if (!Boolean.TRUE.equals(account.getEnabled())) {
                throw new BusinessException("云账户已停用: " + encoded);
            }
            return account;
        }
        if (BackupAccountRef.SOURCE_OAUTH.equals(ref.source())) {
            StorageProvider provider = parseProvider(ref.provider());
            OAuthToken token = provider == StorageProvider.CLOUD115
                    ? oauthTokenRepository.findByAccountId(ref.accountRef())
                    .orElseThrow(() -> new BusinessException("115 账号不存在: " + encoded))
                    : oauthTokenRepository.findById(parseId(ref.accountRef()))
                    .orElseThrow(() -> new BusinessException("百度账号不存在: " + encoded));
            if (token.getProvider() != provider || isReauthRequired(token)
                    || token.getAccessToken() == null || token.getAccessToken().isBlank()) {
                throw new BusinessException("账号未授权或 token 已失效，请先到「设置 → 云账户」重新授权: " + encoded);
            }
            return new OAuthStorageAccount(token.getId(), token.getAccountId(), provider);
        }
        throw new BusinessException("不支持的账户来源: " + ref.source());
    }

    public StorageProvider providerOf(BackupAccountRef ref) {
        if (BackupAccountRef.SOURCE_OAUTH.equals(ref.source())) {
            return parseProvider(ref.provider());
        }
        return cloudAccountRepository.findById(parseId(ref.accountRef()))
                .map(CloudAccount::getProvider)
                .orElseThrow(() -> new BusinessException("云账户不存在: " + ref.encode()));
    }

    /** 解析一个或多个账户引用；为空时抛错，由调用方给页面明确引导。 */
    public BackupAccountRef require(String encoded) {
        BackupAccountRef ref = BackupAccountRef.decode(encoded);
        StorageAccount account = resolve(ref);
        return new BackupAccountRef(ref.source(), account.getProvider().name(), ref.accountRef(),
                ref.displayName(), Boolean.TRUE, ref.maskedTarget());
    }

    private static StorageProvider parseProvider(String provider) {
        try {
            return StorageProvider.valueOf(provider);
        } catch (Exception e) {
            throw new BusinessException("不支持的账户类型: " + provider);
        }
    }

    private static Long parseId(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception e) {
            throw new BusinessException("账户标识不合法: " + value);
        }
    }

    private static boolean isReauthRequired(OAuthToken token) {
        return Boolean.TRUE.equals(token.getRequiresReauth());
    }

    private static String target(CloudAccount account) {
        String endpoint = account.getEndpoint() == null ? "" : account.getEndpoint();
        String bucket = account.getBucket() == null ? "" : account.getBucket();
        return endpoint + (bucket.isBlank() ? "" : " / " + bucket);
    }

    /** 脱敏：只保留首尾少量字符，用于区分同名账户，不泄露凭证与完整地址。 */
    private static String mask(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String text = value.trim();
        if (text.length() <= 6) {
            return text.charAt(0) + "***";
        }
        return text.substring(0, Math.min(6, text.length() - 3)) + "***";
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
