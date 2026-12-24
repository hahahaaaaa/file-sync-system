package com.synccloud.filesync.reader.spi;

import java.util.List;
import java.util.Optional;

/** G17/G22: 书源读取 SPI。PG 为唯一真源，不做双写。 */
public interface BookSourceStore {
    Optional<BookSourceRecord> findByUrl(String bookSourceUrl);

    Optional<BookSourceRecord> findById(Long id);

    List<BookSourceRecord> listEnabledForReader();

    List<BookSourceRecord> listAll();

    /** G02: 幂等导入，按 book_source_url upsert，返回新增条数。 */
    int upsertAll(List<BookSourceRecord> records);

    void setEnabledForReader(Long id, boolean enabled);

    void updateStatus(Long id, String status, String lastError);

    void invalidate();
}
