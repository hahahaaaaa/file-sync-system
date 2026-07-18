package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.CloudAccountDTO;
import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.repository.CloudAccountRepository;
import com.synccloud.filesync.storage.StorageProvider;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class CloudAccountServiceTest {
    @Mock
    private CloudAccountRepository cloudAccountRepository;

    @InjectMocks
    private CloudAccountService cloudAccountService;

    @Captor
    private ArgumentCaptor<CloudAccount> accountCaptor;

    @Test
    void updateShouldNotOverwriteSecretWhenBlank() {
        CloudAccount existing = CloudAccount.builder()
                .id(1L)
                .name("oss")
                .provider(StorageProvider.ALIYUN_OSS)
                .enabled(true)
                .endpoint("https://oss-cn-shenzhen.aliyuncs.com")
                .bucket("bkt")
                .prefix("")
                .accessKeyId("ak")
                .accessKeySecret("secret-old")
                .accessKeySecretEnv("ENV_OLD")
                .sessionToken("token-old")
                .sessionTokenEnv("TOKEN_ENV_OLD")
                .build();

        when(cloudAccountRepository.findById(1L)).thenReturn(Optional.of(existing));
        when(cloudAccountRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CloudAccountDTO dto = CloudAccountDTO.builder()
                .name("oss2")
                .provider(StorageProvider.ALIYUN_OSS)
                .enabled(true)
                .endpoint("https://oss-cn-shenzhen.aliyuncs.com")
                .bucket("bkt")
                .prefix("")
                .accessKeyId("ak2")
                .accessKeySecret("")
                .accessKeySecretEnv("ENV_NEW")
                .sessionToken("")
                .sessionTokenEnv("TOKEN_ENV_NEW")
                .build();

        cloudAccountService.update(1L, dto);

        verify(cloudAccountRepository).save(accountCaptor.capture());
        CloudAccount saved = accountCaptor.getValue();
        Assertions.assertEquals("secret-old", saved.getAccessKeySecret());
        Assertions.assertEquals("ENV_NEW", saved.getAccessKeySecretEnv());
        Assertions.assertEquals("token-old", saved.getSessionToken());
        Assertions.assertEquals("TOKEN_ENV_NEW", saved.getSessionTokenEnv());
    }
}

