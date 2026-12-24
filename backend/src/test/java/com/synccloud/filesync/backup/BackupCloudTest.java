package com.synccloud.filesync.backup;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.storage.*;
import com.synccloud.filesync.storage.impl.BaiduPanStorageClient;
import com.synccloud.filesync.storage.impl.Cloud115StorageClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BackupCloudTest {
    @TempDir Path dir;

    @ParameterizedTest
    @EnumSource(StorageProvider.class)
    void uploadsExistingEncryptedPackageThenReadsFromSelectedDrive(StorageProvider provider) throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/postgres/V47__system_backup.sql")).execute(ds);
        var db = new JdbcTemplate(ds);
        var client = mock(StorageProviderClient.class);
        when(client.provider()).thenReturn(provider);
        var account = mock(StorageAccount.class);
        when(account.getProvider()).thenReturn(provider);
        var resolver = mock(BackupAccountResolver.class);
        var ref = new BackupAccountRef(provider == StorageProvider.CLOUD115 || provider == StorageProvider.BAIDU_PAN
                ? BackupAccountRef.SOURCE_OAUTH : BackupAccountRef.SOURCE_CLOUD,provider.name(),"7","drive",true,null);
        when(resolver.require(ref.encode())).thenReturn(ref);
        when(resolver.resolve(ref)).thenReturn(account);
        var cloud = new ConcurrentHashMap<String,byte[]>();
        doAnswer(call -> {
            cloud.put(call.getArgument(2),Files.readAllBytes(call.getArgument(1,Path.class)));
            return null;
        }).when(client).uploadFile(eq(account),any(Path.class),anyString());
        when(client.downloadStream(eq(account),anyString())).thenAnswer(call ->
                new ByteArrayInputStream(cloud.get(call.getArgument(1,String.class))));
        var jobs = new SystemBackupJobs(db,new ObjectMapper(),null,resolver,new StorageClientFactory(List.of(client)),null,null,null);
        ReflectionTestUtils.setField(jobs,"directory",dir);
        try {
            String local = UUID.randomUUID().toString();
            byte[] original = {70,83,83,49,1,2,3};
            Files.write(jobs.file(local),original);
            String hash = HexFormat.of().formatHex(BackupArchive.digest().digest(original));
            db.update("insert into backup_job(id,kind,status,summary,created_ms,digest) values (?,'LOCAL','SUCCESS','test',1,?)",local,hash);
            String id = jobs.upload(local,ref.encode(),"system-backups/plan/202612").get("jobId");
            for (int i=0; i<100 && !"SUCCESS".equals(jobs.job(id).get("status")); i++) Thread.sleep(50);
            assertEquals("SUCCESS",jobs.job(id).get("status"));
            String remote = jobs.job(id).get("remote_key").toString();
            assertEquals("system-backups/plan/202612/" + id + ".zip.enc",remote);
            Files.delete(jobs.file(id));
            Files.delete(jobs.file(local));
            when(client.list(account,"system-backups/","/",null,100)).thenReturn(StorageListResult.builder()
                    .objects(List.of(StorageObject.builder().key("system-backups/plan/").type(StorageObjectType.DIRECTORY).build()))
                    .nextMarker("next").build());
            var page = new ObjectMapper().valueToTree(jobs.list(ref.encode(),"system-backups",null));
            assertEquals("system-backups/plan",page.path("items").get(0).path("key").asText());
            assertEquals("next",page.path("marker").asText());
            try (var in = jobs.download(ref.encode(),remote)) { assertArrayEquals(original,in.readAllBytes()); }
        } finally { jobs.stop(); }
    }

    @Test void baiduRequestsDownloadMetadataOnSelectedAccount() throws Exception {
        var api = mock(BaiduPanApiClient.class);
        var mapper = new ObjectMapper();
        var client = new BaiduPanStorageClient(api,null,null,mapper);
        when(api.xpanFileGet(eq("list"),anyMap(),eq(9L))).thenReturn(mapper.readTree(
                "{\"list\":[{\"server_filename\":\"backup.zip.enc\",\"fs_id\":123}]}"));
        when(api.xpanMultimediaGet("filemetas",Map.of("fsids","[123]","dlink","1"),9L))
                .thenReturn(mapper.readTree("{\"list\":[{\"size\":42}]}"));
        var account = new OAuthStorageAccount(9L,"selected",StorageProvider.BAIDU_PAN);
        assertEquals(42L,client.head(account,"dir/backup.zip.enc").getSize());
    }

    @Test void cloud115DownloadKeepsSelectedAccount() throws Exception {
        var api = mock(Cloud115ApiClient.class);
        var client = new Cloud115StorageClient(api);
        when(api.getFileInfoByPath("/dir/a.zip.enc","selected")).thenReturn(Map.of("pick_code","fixture"));
        when(api.getDownloadStream("fixture","selected")).thenReturn(new ByteArrayInputStream(new byte[]{42}));
        var account = new OAuthStorageAccount(9L,"selected",StorageProvider.CLOUD115);
        try (var in = client.downloadStream(account,"dir/a.zip.enc")) { assertEquals(42,in.read()); }
    }
}
