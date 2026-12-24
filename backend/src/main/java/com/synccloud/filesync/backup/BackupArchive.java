package com.synccloud.filesync.backup;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.function.*;
import java.util.zip.*;

import static com.synccloud.filesync.backup.BackupCatalog.*;

@Component
final class BackupArchive {
    private static final int ROW_LIMIT = 64 * 1024 * 1024;
    private static final long TOTAL_LIMIT = 16L << 30;
    private static final String FORMAT = "fss-system-backup";
    private static final TypeReference<Map<String,String>> ROW = new TypeReference<>() {};
    private final ObjectMapper json = new ObjectMapper();

    record Section(String module, String category, int schemaVersion, String path, long count, long bytes, String sha256) {}
    record Manifest(String format, int version, String packageId, long createdAt, List<Section> modules) {}

    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    static String hex(MessageDigest hash) { return HexFormat.of().formatHex(hash.digest()); }

    private static class Meter {
        final MessageDigest hash = digest();
        long count;
        long bytes;
        void add(byte[] data) {
            check(data.length <= ROW_LIMIT, "单条记录超过 64 MiB");
            hash.update(data);
            hash.update((byte)10);
            count++;
            bytes += data.length + 1;
        }
        Section section(Part p) {
            return new Section(p.module(), p.category(), 1, p.path(), count, bytes, hex(hash));
        }
    }

    Manifest write(Path path, String password, Collection<Part> parts,
                   BiConsumer<Part, Consumer<Map<String,String>>> source) throws IOException {
        List<Section> sections = new ArrayList<>();
        long size = 0;
        try (OutputStream file = Files.newOutputStream(path);
             ZipOutputStream zip = new ZipOutputStream(BackupEnvelope.seal(file, password))) {
            for (Part p : parts) {
                zip.putNextEntry(new ZipEntry(p.path()));
                Meter meter = new Meter();
                source.accept(p, row -> {
                    try {
                        byte[] bytes = json.writeValueAsBytes(row);
                        meter.add(bytes);
                        zip.write(bytes);
                        zip.write(10);
                    } catch (IOException ex) { throw new UncheckedIOException(ex); }
                });
                zip.closeEntry();
                size += meter.bytes;
                check(size <= TOTAL_LIMIT, "备份超过 16 GiB，请分批导出");
                sections.add(meter.section(p));
            }
            Manifest manifest = new Manifest(FORMAT, 1, UUID.randomUUID().toString(), System.currentTimeMillis(), sections);
            zip.putNextEntry(new ZipEntry("manifest.json"));
            zip.write(json.writeValueAsBytes(manifest));
            zip.closeEntry();
            return manifest;
        }
    }

    // Consume in registry order, never extract a path supplied by the archive.
    Manifest read(Path path, String password, BiConsumer<Part, Map<String,String>> sink) throws IOException {
        try (InputStream file = Files.newInputStream(path);
             InputStream plain = BackupEnvelope.open(file, password);
             ZipInputStream zip = new ZipInputStream(plain)) {
            List<Section> sections = new ArrayList<>();
            int next = 0;
            long total = 0;
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if ("manifest.json".equals(entry.getName())) {
                    byte[] bytes = zip.readNBytes(1024 * 1024);
                    check(bytes.length < 1024 * 1024 && zip.getNextEntry() == null, "清单异常");
                    plain.transferTo(OutputStream.nullOutputStream());
                    Manifest manifest = json.readValue(bytes, Manifest.class);
                    check(FORMAT.equals(manifest.format) && manifest.version == 1 && !sections.isEmpty()
                            && sections.equals(manifest.modules), "版本不支持或清单不匹配");
                    return manifest;
                }
                while (next < PARTS.size() && !PARTS.get(next).path().equals(entry.getName())) next++;
                check(next < PARTS.size(), "未知、重复或乱序的备份内容");
                Part p = PARTS.get(next++);
                Meter meter = new Meter();
                BufferedInputStream in = new BufferedInputStream(zip, 65536);
                ByteArrayOutputStream line = new ByteArrayOutputStream();
                int b;
                while ((b = in.read()) != -1) {
                    check(++total <= TOTAL_LIMIT && line.size() <= ROW_LIMIT, "备份展开大小超限");
                    if (b != 10) {
                        line.write(b);
                        continue;
                    }
                    byte[] bytes = line.toByteArray();
                    meter.add(bytes);
                    Map<String,String> row = json.readValue(bytes, ROW);
                    check(row != null && p.columns().containsAll(row.keySet()) && row.get(p.pk()) != null,
                            "备份字段不符合类别定义");
                    sink.accept(p, row);
                    line.reset();
                }
                check(line.size() == 0, "不完整的记录");
                sections.add(meter.section(p));
            }
            throw new IOException("缺少清单");
        }
    }
}
