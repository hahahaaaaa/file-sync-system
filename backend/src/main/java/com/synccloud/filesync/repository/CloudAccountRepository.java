package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.storage.StorageProvider;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CloudAccountRepository extends JpaRepository<CloudAccount, Long> {
    List<CloudAccount> findByProviderAndEnabledOrderByIdDesc(StorageProvider provider, Boolean enabled);
    List<CloudAccount> findByEnabledOrderByIdDesc(Boolean enabled);
}

