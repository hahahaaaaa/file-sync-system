package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.EmbyAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface EmbyAccountRepository extends JpaRepository<EmbyAccount, Long> {
    List<EmbyAccount> findByEnabledOrderByIdDesc(Boolean enabled);
}

