package cn.dandaner.tvadb.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import cn.dandaner.tvadb.core.adb.AdbConnection;

/**
 * 通过 WiFi adb 把 APK 装到电视上。
 *
 * <p>优先用 PackageInstaller 会话（Android 7+）：<code>cmd package install-create</code> →
 * <code>install-write -S 大小 ... -</code> 把内容从 stdin 直接灌进去 → <code>install-commit</code>。
 * 不落临时文件。老系统没有 cmd 时退回「sync 推到 /data/local/tmp + pm install」。
 */
public final class AdbInstall {
    public interface Progress {
        void onProgress(int percent);
    }

    public interface Stage {
        void onStage(String stage);
    }

    private static final Pattern SESSION = Pattern.compile("install session \\[(\\d+)]");
    private static final Pattern FAILURE = Pattern.compile("Failure \\[([^\\]]+)]");
    private static final long COMMIT_TIMEOUT = 10 * 60_000L;

    private AdbInstall() {
    }

    /** 返回值是设备侧的 Success 提示，失败抛异常。 */
    public static String install(AdbConnection connection, InputStream input, long size,
                                 String fileName, Progress progress, Stage stage)
        throws IOException {
        String name = sanitize(fileName);
        String created = connection.exec(
            "cmd package install-create -r -t -S " + size, 60_000);
        var matcher = SESSION.matcher(created);
        if (!created.contains("Success") || !matcher.find()) {
            if (looksUnsupported(created)) {
                return installLegacy(connection, input, size, name, progress, stage);
            }
            throw new IOException(explain(created, "电视拒绝了创建安装会话"));
        }
        String session = matcher.group(1);
        try {
            writeTo(connection, input, size, session, name, progress);
            if (stage != null) stage.onStage("正在安装…");
            progress.onProgress(100);
            String commit = connection.exec("cmd package install-commit " + session, COMMIT_TIMEOUT);
            if (!commit.contains("Success")) {
                throw new IOException(explain(commit, "安装失败"));
            }
            return commit.trim();
        } catch (IOException e) {
            try {
                connection.exec("cmd package install-abandon " + session, 30_000);
            } catch (IOException ignored) {
            }
            throw e;
        }
    }

    private static void writeTo(AdbConnection connection, InputStream input, long size,
                                String session, String name, Progress progress) throws IOException {
        String command = "cmd package install-write -S " + size + " " + session + " "
            + AdbText.shellQuote(name) + " -";
        var sink = new StdinSink(connection, command);
        try {
            var buffer = new byte[64 * 1024];
            long sent = 0;
            int count;
            while ((count = input.read(buffer)) > 0) {
                sink.write(buffer, 0, count);
                sent += count;
                if (size > 0) {
                    progress.onProgress((int) Math.min(99, sent * 100 / size));
                }
            }
            sink.finish();
        } finally {
            sink.close();
        }
    }

    /** Android 7 以下没有 cmd package install-*：推文件再 pm install。 */
    private static String installLegacy(AdbConnection connection, InputStream input, long size,
                                        String name, Progress progress, Stage stage)
        throws IOException {
        String remote = "/data/local/tmp/" + name;
        if (stage != null) stage.onStage("老系统：正在上传安装包…");
        AdbSync.push(connection, remote, input, size, percent -> progress.onProgress(percent));
        if (stage != null) stage.onStage("正在安装…");
        String output = connection.exec("pm install -r -t " + remote, COMMIT_TIMEOUT);
        connection.exec("rm -f " + remote, 20_000);
        if (!output.contains("Success")) {
            throw new IOException(explain(output, "安装失败"));
        }
        return output.trim();
    }

    private static boolean looksUnsupported(String output) {
        String text = output.toLowerCase();
        return text.contains("unknown command") || text.contains("can't find service")
            || text.contains("unknown option") || text.contains("no such file")
            || text.contains("inaccessible") || text.contains("unsupported");
    }

    /**
     * 把写进来的内容当 stdin 送进 exec 流。收尾时先等命令结束、读到输出再关流 ——
     * 先发 CLSE 会把 adbd 的 stdout 一起关掉，Success 就看不见了。
     */
    private static final class StdinSink extends OutputStream {
        private final AdbConnection.AdbStream stream;
        private final byte[] buffer = new byte[64 * 1024];
        private int count;
        private boolean written;

        StdinSink(AdbConnection connection, String command) throws IOException {
            stream = connection.execStream(command, 20_000);
        }

        @Override
        public void write(int b) throws IOException {
            if (count == buffer.length) flushBuffer();
            buffer[count++] = (byte) b;
        }

        @Override
        public void write(byte[] data, int offset, int length) throws IOException {
            while (length > 0) {
                if (count == buffer.length) flushBuffer();
                int chunk = Math.min(length, buffer.length - count);
                System.arraycopy(data, offset, buffer, count, chunk);
                count += chunk;
                offset += chunk;
                length -= chunk;
            }
        }

        private void flushBuffer() throws IOException {
            if (count == 0) return;
            stream.write(buffer, 0, count);
            written = true;
            count = 0;
        }

        void finish() throws IOException {
            flushBuffer();
            String output = new String(stream.readUntilClosed(COMMIT_TIMEOUT), StandardCharsets.UTF_8);
            if (!output.contains("Success")) {
                throw new IOException(explain(output, "写入安装会话失败"));
            }
        }

        @Override
        public void close() throws IOException {
            stream.close();
        }
    }

    private static String explain(String output, String fallback) {
        var matcher = FAILURE.matcher(output);
        if (matcher.find()) return matcher.group(1).trim();
        for (var line : output.split("\n")) {
            String text = line.trim();
            if (text.startsWith("Failure") || text.startsWith("Error")
                || text.startsWith("Exception")) {
                return text;
            }
        }
        String trimmed = output.trim();
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static String sanitize(String name) {
        String file = name == null ? "" : name;
        int slash = Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'));
        if (slash >= 0) file = file.substring(slash + 1);
        file = file.replaceAll("[^A-Za-z0-9._-]", "_");
        return file.isEmpty() ? "app.apk" : file;
    }
}
