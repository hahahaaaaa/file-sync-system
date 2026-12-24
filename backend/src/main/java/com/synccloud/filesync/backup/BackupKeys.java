package com.synccloud.filesync.backup;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static com.synccloud.filesync.backup.BackupCatalog.check;

/** Browser sessions and API tickets are revoked together when the key changes. */
@Service
class BackupKeys {
    private final JdbcTemplate db;
    private final Path wrapper;
    private final String initial;
    private final SecureRandom random = new SecureRandom();
    private final Map<String,Ticket> tickets = new ConcurrentHashMap<>();
    // Closing a browser discards its cookie without notifying the server. Bound stale entries.
    private final Map<String,Boolean> browserSessions = new LinkedHashMap<>(16, 0.75f, true);
    private record Ticket(long revision, long expires) {}
    private long revision = -1;
    private String active;

    BackupKeys(JdbcTemplate db, @Value("${backup.key-directory:${user.home}/.file-sync-system}") Path directory,
               @Value("${FSS_BACKUP_PLAN_KEY:}") String initial) {
        this.db = db;
        wrapper = directory.resolve("backup.wrap");
        this.initial = initial;
    }

    private String nonce() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String wrappingKey(boolean create) throws IOException {
        if (create && Files.notExists(wrapper)) {
            Files.createDirectories(wrapper.getParent());
            if (wrapper.getFileSystem().supportedFileAttributeViews().contains("posix"))
                Files.createFile(wrapper,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            else Files.createFile(wrapper);
            Files.writeString(wrapper,nonce(),StandardOpenOption.WRITE);
        }
        return Files.readString(wrapper);
    }

    private synchronized void refresh() throws IOException {
        var state = db.queryForMap("select revision,sealed_key from backup_key_config where id=1");
        long version = ((Number)state.get("revision")).longValue();
        if (version == revision) return;
        if (version == 0) active = initial;
        else {
            byte[] encrypted = Base64.getDecoder().decode((String)state.get("sealed_key"));
            try (var in = BackupEnvelope.open(new ByteArrayInputStream(encrypted),wrappingKey(false))) {
                active = new String(in.readAllBytes(),StandardCharsets.UTF_8);
            }
        }
        revision = version;
        tickets.clear();
        browserSessions.clear();
    }

    synchronized boolean configured() throws IOException {
        refresh();
        return active != null && !active.isBlank();
    }

    synchronized String current() throws IOException {
        check(configured() && active.length() >= 12 && active.length() <= 512,"请先设置 12 至 512 位的备份密钥");
        return active;
    }

    private boolean matches(String supplied) {
        return MessageDigest.isEqual(active.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8));
    }

    synchronized Map<String,Object> save(String previous, String next) throws IOException {
        if (configured() && !matches(previous)) throw new SecurityException();
        check(!next.isBlank() && next.length() >= 12 && next.length() <= 512,"备份密钥应为 12 至 512 位");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var out = BackupEnvelope.seal(bytes,wrappingKey(true))) {
            out.write(next.getBytes(StandardCharsets.UTF_8));
        }
        check(db.update("update backup_key_config set sealed_key=?, revision=revision+1 where id=1 and revision=?",
                Base64.getEncoder().encodeToString(bytes.toByteArray()),revision) == 1,"设置已变化，请刷新后重试");
        return unlock(next);
    }

    synchronized Map<String,Object> unlock(String supplied) throws IOException {
        if (!configured() || !matches(supplied)) throw new SecurityException();
        String ticket = nonce();
        long now = System.currentTimeMillis();
        tickets.values().removeIf(t -> t.expires <= now);
        tickets.put(ticket,new Ticket(revision,now + 3600000L));
        return Map.of("configured",true,"ticket",ticket);
    }

    synchronized void require(String ticket) throws IOException {
        refresh();
        var entry = tickets.get(ticket);
        if (entry == null || entry.revision != revision || entry.expires <= System.currentTimeMillis())
            throw new SecurityException();
    }

    synchronized String startSession(String ticket, String previous) throws IOException {
        require(ticket);
        tickets.remove(ticket);
        browserSessions.remove(previous);
        if (browserSessions.size() >= 1024) browserSessions.remove(browserSessions.keySet().iterator().next());
        browserSessions.put(ticket, true);
        return ticket;
    }

    synchronized boolean hasSession(String id) throws IOException {
        refresh();
        return browserSessions.get(id) != null;
    }

    synchronized void lock(String ticket) {
        tickets.remove(ticket);
        browserSessions.remove(ticket);
    }
}
