package com.synccloud.filesync.backup;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;

/** Bounded authenticated frames so that GCM verification never buffers a whole library.
 * A new salt derives a unique key per archive. An authenticated empty frame seals EOF. */
final class BackupEnvelope {
    private static final int MAGIC = 0x46535331; // FSS1
    private static final int BLOCK = 256 * 1024;
    private static final int TAG = 16;

    private BackupEnvelope() {}

    private static SecretKey derive(String password, byte[] salt) throws IOException {
        if (password == null || password.isBlank() || password.length() < 12 || password.length() > 512)
            throw new IOException("恢复口令应为 12 至 512 位");
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 600000, 256);
        try {
            return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded(), "AES");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        } finally {
            spec.clearPassword();
        }
    }

    private static byte[] frame(SecretKey key, long index, int mode, byte[] bytes, int len) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] nonce = ByteBuffer.allocate(12).putInt(MAGIC).putLong(index).array();
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            return cipher.doFinal(bytes, 0, len);
        } catch (GeneralSecurityException e) {
            throw new IOException("恢复口令不正确或备份包损坏", e);
        }
    }

    static OutputStream seal(OutputStream output, String password) throws IOException {
        DataOutputStream out = new DataOutputStream(output);
        byte[] salt = new byte[32];
        new SecureRandom().nextBytes(salt);
        SecretKey key = derive(password, salt);
        out.writeInt(MAGIC);
        out.write(salt);
        return new BufferedOutputStream(new OutputStream() {
            private long index;
            @Override public void write(int b) throws IOException { write(new byte[]{(byte)b}); }
            @Override public void write(byte[] b, int off, int len) throws IOException {
                while (len > 0) {
                    int n = Math.min(BLOCK, len);
                    byte[] data = frame(key, index++, Cipher.ENCRYPT_MODE, Arrays.copyOfRange(b, off, off + n), n);
                    out.writeInt(data.length);
                    out.write(data);
                    off += n;
                    len -= n;
                }
            }
            @Override public void close() throws IOException {
                out.writeInt(TAG);
                out.write(frame(key, index, Cipher.ENCRYPT_MODE, new byte[0], 0));
                out.close();
            }
        }, BLOCK);
    }

    static InputStream open(InputStream input, String password) throws IOException {
        DataInputStream in = new DataInputStream(input);
        if (in.readInt() != MAGIC) throw new IOException("未知备份格式");
        byte[] salt = new byte[32];
        in.readFully(salt);
        SecretKey key = derive(password, salt);
        return new InputStream() {
            private long index;
            private ByteArrayInputStream current = new ByteArrayInputStream(new byte[0]);
            private boolean done;
            private boolean availableFrame() throws IOException {
                if (done) return false;
                if (current.available() > 0) return true;
                int n = in.readInt();
                if (n < TAG || n > BLOCK + TAG) throw new IOException("备份包损坏");
                byte[] data = new byte[n];
                in.readFully(data);
                current = new ByteArrayInputStream(frame(key, index++, Cipher.DECRYPT_MODE, data, n));
                if (n == TAG) {
                    done = true;
                    if (in.read() != -1) throw new IOException("备份包尾部异常");
                }
                return !done;
            }
            @Override public int read() throws IOException { return availableFrame() ? current.read() : -1; }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                return availableFrame() ? current.read(b, off, len) : -1;
            }
            @Override public void close() throws IOException { in.close(); }
        };
    }
}
