package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ClientDevice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface ClientDeviceRepository extends JpaRepository<ClientDevice, String> {
}
