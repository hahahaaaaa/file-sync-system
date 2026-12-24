package com.synccloud.filesync.backup;

import com.fasterxml.jackson.databind.*;
import com.synccloud.filesync.service.CrawlerSecretService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class BackupEndpointTest {
    private String ticket = "";
    private static final String PASSWORD = "fixture-restore-backup";
    private final ObjectMapper json = new ObjectMapper();
    private MockMvc mvc;

    @Test void categoryPagesPrioritizeBlockedRecordsBeforePagination() {
        var items = new ArrayList<SystemRestore.Diff>();
        for (int i=0; i<50; i++)
            items.add(new SystemRestore.Diff("SYNC/tasks:"+i,"task","ADD",List.of(),List.of()));
        items.add(new SystemRestore.Diff("LEGACY/shelf","shelf","MERGE",List.of(),List.of()));
        items.add(new SystemRestore.Diff("SYNC/tasks:51:extra","blocked","BLOCKED",List.of("cloud_account:1"),List.of()));
        var index = new SystemBackupController.DiffIndex(items);
        assertEquals(Map.of("ADD",50,"BLOCKED",1),index.totals.get("SYNC/tasks"));
        assertEquals("BLOCKED",index.page("SYNC/tasks",0).get(0).action());
        assertEquals(1,index.page("SYNC/tasks",1).size());
        assertEquals("MERGE",index.page("LEGACY/shelf",0).get(0).action());
        assertTrue(index.page("STORAGE/cloud",0).isEmpty());
    }

    private JsonNode send(Map<String,Object> command, byte[] file) throws Exception {
        var request = multipart("/backup");
        request.header("X-Backup-Session",ticket).param("request",json.writeValueAsString(command));
        if (file != null) request.file("file",file);
        var response = mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray()).get("data");
    }

    @Test void browserUnlockSurvivesNavigationUntilLockedOrKeyChanges(@TempDir Path dir) throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/postgres/V48__backup_key.sql")).execute(ds);
        var keys = new BackupKeys(new JdbcTemplate(ds),dir,PASSWORD);
        mvc = MockMvcBuilders.standaloneSetup(new SystemBackupController(null,null,null,null,null,null,null,json,keys)).build();
        var login = multipart("/backup").secure(true).header("Sec-Fetch-Site","same-origin")
                .header("X-Backup-Session","browser").param("request",json.writeValueAsString(Map.of("action","UNLOCK","currentKey",PASSWORD)));
        var response = mvc.perform(login).andExpect(status().isOk()).andReturn().getResponse();
        var cookie = response.getCookie("FSS_BACKUP_SESSION");
        assertNotNull(cookie);
        assertTrue(cookie.isHttpOnly() && cookie.getSecure());
        assertEquals(-1,cookie.getMaxAge());
        assertTrue(response.getHeader("Set-Cookie").contains("SameSite=Strict"));
        assertFalse(response.getContentAsString().contains(cookie.getValue()));
        var modules = multipart("/backup").header("Sec-Fetch-Site","same-origin")
                .header("X-Backup-Session","browser").param("request","{\"action\":\"MODULES\"}");
        mvc.perform(modules).andExpect(status().isForbidden());
        mvc.perform(modules.cookie(cookie)).andExpect(status().isOk());
        mvc.perform(multipart("/backup").cookie(cookie).header("X-Backup-Session","browser")
                .header("Sec-Fetch-Site","cross-site").param("request","{\"action\":\"MODULES\"}")).andExpect(status().isForbidden());
        var locked = mvc.perform(multipart("/backup").cookie(cookie).header("Sec-Fetch-Site","same-origin")
                .header("X-Backup-Session","browser").param("request","{\"action\":\"LOCK\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        assertEquals(0,locked.getCookie("FSS_BACKUP_SESSION").getMaxAge());
        mvc.perform(modules).andExpect(status().isForbidden());
        var next = mvc.perform(login).andReturn().getResponse().getCookie("FSS_BACKUP_SESSION");
        assertTrue(keys.hasSession(next.getValue()));
        keys.save(PASSWORD,"new-fixture-password");
        assertFalse(keys.hasSession(next.getValue()));
    }

    @Test void singleRouteHandlesEndToEndWithoutSendingRowDataToClient(@TempDir Path dir) throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/postgres/V47__system_backup.sql")).execute(ds);
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/postgres/V48__backup_key.sql")).execute(ds);
        var db = new JdbcTemplate(ds);
        var keys = new BackupKeys(db,dir,"");
        db.execute("create table rename_rule(id bigint generated by default as identity primary key,name varchar,replace_config varchar)");
        db.update("insert into rename_rule(name,replace_config) values ('demo','private fixture')");
        var archive = new BackupArchive();
        var rows = new BackupRows(db,new CrawlerSecretService("fixture"),new com.synccloud.filesync.config.WebDavProperties());
        var jobs = new SystemBackupJobs(db,json,new DataSourceTransactionManager(ds),null,null,archive,rows,keys);
        ReflectionTestUtils.setField(jobs,"directory",dir);
        var controller = new SystemBackupController(jobs,rows,archive,new SystemRestore(rows,archive,json),null,null,null,json,keys);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        try {
            mvc.perform(multipart("/backup").param("request","{}")).andExpect(status().isForbidden());
            assertFalse(send(Map.of("action","KEY_STATUS"),null).path("configured").asBoolean());
            var setup = send(Map.of("action","SET_KEY","newKey",PASSWORD),null);
            assertFalse(setup.toString().contains(PASSWORD));
            assertFalse(db.queryForObject("select sealed_key from backup_key_config",String.class).contains(PASSWORD));
            ticket = setup.get("ticket").asText();
            assertEquals(PASSWORD,new BackupKeys(db,dir,"old-environment-value").current());
            assertEquals(1,send(Map.of("action","ESTIMATE","scope",List.of(Map.of(
                    "module","SYSTEM","category","webdav","selection","ALL"))),null).get("SYSTEM/webdav").asInt());
            var scope = List.of(Map.of("module","FILE_RULES","category","rename","selection","ALL"));
            var export = send(Map.of("action","EXPORT","scope",scope,"destination",Map.of("type","LOCAL")),null);
            String id = export.get("jobId").asText();
            for (int i=0; i<100 && !"SUCCESS".equals(jobs.job(id).get("status")); i++) Thread.sleep(100);
            assertEquals("SUCCESS",send(Map.of("action","JOB","id",id),null).path("status").asText());
            byte[] bytes = mvc.perform(multipart("/backup").header("X-Backup-Session",ticket)
                    .param("request",json.writeValueAsString(Map.of("action","DOWNLOAD","id",id))))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            db.update("delete from rename_rule");
            var loaded = send(Map.of("action","IMPORT"),bytes);
            assertFalse(loaded.toString().contains("private fixture"));
            var preview = send(Map.of("action","PREVIEW","scope",scope,"importId",loaded.path("importId").asText()),null);
            assertEquals(1,preview.path("totals").path("ADD").asInt());
            assertEquals(1,preview.path("categories").path("FILE_RULES/rename").path("ADD").asInt());
            var page = send(Map.of("action","DIFF","key","FILE_RULES/rename","previewId",preview.path("previewId").asText()),null);
            assertEquals(1,page.size());
            assertEquals("ADD",page.get(0).path("action").asText());
            assertEquals(0,db.queryForObject("select count(*) from rename_rule",Integer.class));
            var confirm = Map.<String,Object>of("action","RESTORE","previewId",preview.path("previewId").asText(),"confirmed",true);
            assertEquals(send(confirm,null),send(confirm,null));
            assertEquals("private fixture",db.queryForObject("select replace_config from rename_rule",String.class));
            mvc.perform(multipart("/backup").param("request",json.writeValueAsString(Map.of("action","SET_KEY",
                    "currentKey","wrong","newKey","new fixture password")))).andExpect(status().isForbidden());
            var changed = send(Map.of("action","SET_KEY","currentKey",PASSWORD,"newKey","new fixture password"),null);
            assertThrows(SecurityException.class, () -> keys.require(ticket));
            ticket = changed.get("ticket").asText();
            assertEquals("{\"configured\":true}",send(Map.of("action","KEY_STATUS"),null).toString());
            assertTrue(send(Map.of("action","IMPORT","password",PASSWORD),bytes).has("importId"));
        } finally { jobs.stop(); }
    }
}
