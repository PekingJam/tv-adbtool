package cn.dandaner.tvadb.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import cn.dandaner.tvadb.core.adb.AdbConnection;

/**
 * adb 的 sync 服务（文件推送）。只有老电视没有 <code>cmd package install-write</code>
 * 时才会用到：先把 APK 推到 /data/local/tmp，再 pm install。
 *
 * <p>帧格式：4 字节大端长度 + 4 字节 id + 负载。SEND 的长度是「路径,mode」字符串的长度，
 * 写错 adbd 会直接 CLSE。
 */
public final class AdbSync {
    public interface Progress {
        void onProgress(int percent);
    }

    private static final int CHUNK = 64 * 1024;

    private AdbSync() {
    }

    public static void push(AdbConnection connection, String remotePath, InputStream input,
                            long size, Progress progress) throws IOException {
        try (var stream = connection.execStream("sync:", 20_000)) {
            sendFrame(stream, "SEND", (remotePath + ",33188").getBytes(StandardCharsets.UTF_8),
                0, 0);

            var buffer = new byte[CHUNK];
            long sent = 0;
            while (true) {
                int count = input.read(buffer);
                if (count < 0) break;
                if (count == 0) continue;
                sendFrame(stream, "DATA", buffer, 0, count);
                sent += count;
                if (progress != null && size > 0) {
                    progress.onProgress((int) Math.min(100, sent * 100 / size));
                }
            }
            sendFrame(stream, "DONE", null, 0, 0);

            var id = readId(stream);
            int length = readLength(stream);
            if (!"OKAY".equals(id)) {
                var message = new byte[Math.max(0, Math.min(length, 4096))];
                if (message.length > 0) stream.readFully(message, 0, message.length, 20_000);
                throw new IOException("推送文件失败：" + new String(message, StandardCharsets.UTF_8).trim());
            }
            sendFrame(stream, "QUIT", null, 0, 0);
        }
    }

    private static void sendFrame(AdbConnection.AdbStream stream, String id, byte[] payload,
                                  int offset, int length) throws IOException {
        var frame = new byte[8 + length];
        frame[0] = (byte) id.charAt(0);
        frame[1] = (byte) id.charAt(1);
        frame[2] = (byte) id.charAt(2);
        frame[3] = (byte) id.charAt(3);
        putBe32(frame, 4, length);
        if (length > 0) System.arraycopy(payload, offset, frame, 8, length);
        stream.write(frame, 0, frame.length);
    }

    private static String readId(AdbConnection.AdbStream stream) throws IOException {
        var id = new byte[4];
        stream.readFully(id, 0, 4, 20_000);
        return new String(id, StandardCharsets.US_ASCII);
    }

    private static int readLength(AdbConnection.AdbStream stream) throws IOException {
        var raw = new byte[4];
        stream.readFully(raw, 0, 4, 20_000);
        return (raw[0] & 0xFF) << 24 | (raw[1] & 0xFF) << 16 | (raw[2] & 0xFF) << 8 | (raw[3] & 0xFF);
    }

    private static void putBe32(byte[] target, int offset, int value) {
        target[offset] = (byte) (value >>> 24);
        target[offset + 1] = (byte) (value >>> 16);
        target[offset + 2] = (byte) (value >>> 8);
        target[offset + 3] = (byte) value;
    }

    /** 让 OutputStream 的适配代码少写一点。 */
    static void copy(InputStream input, OutputStream output) throws IOException {
        var buffer = new byte[CHUNK];
        int count;
        while ((count = input.read(buffer)) > 0) output.write(buffer, 0, count);
    }
}
