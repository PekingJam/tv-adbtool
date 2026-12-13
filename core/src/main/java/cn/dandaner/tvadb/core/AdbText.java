package cn.dandaner.tvadb.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import cn.dandaner.tvadb.core.adb.AdbConnection;

/**
 * 往电视的输入框里打字。
 *
 * <p>两条路：
 * <ul>
 *   <li>普通 ASCII 走系统自带的 <code>input text</code>，不需要在电视上装任何东西；</li>
 *   <li>中文（任何非 ASCII）必须借助输入法组件 ADBKeyboard：
 *       <code>am broadcast -a ADB_INPUT_B64 --es msg &lt;base64&gt;</code>。
 *       它把文字直接提交给当前输入框，所以电视上当前激活的输入法必须是 ADBKeyboard。</li>
 * </ul>
 */
public final class AdbText {
    public static final String IME_PACKAGE = "com.android.adbkeyboard";
    public static final String IME_COMPONENT = "com.android.adbkeyboard/.AdbIME";

    private AdbText() {
    }

    /** 只有可打印 ASCII 和换行时，才能用 input text。 */
    public static boolean isPlainAscii(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t') continue;
            if (c < 0x20 || c > 0x7e) return false;
        }
        return true;
    }

    /**
     * 系统 input 命令只认单行、且空格必须写成 %s（KeyCharacterMap 打不出空格字符）。
     * 多行拆成「输入 + 回车」的序列。
     */
    public static String inputTextCommand(String text) {
        List<String> commands = new ArrayList<>();
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) commands.add("input keyevent 66");
            String line = lines[i];
            if (!line.isEmpty()) {
                commands.add("input text " + shellQuote(line.replace(" ", "%s")));
            }
        }
        if (commands.isEmpty()) commands.add("input text ''");
        return String.join("; ", commands);
    }

    /** ADBKeyboard 的 base64 通道，中文/emoji/空格都能原样进去。 */
    public static String inputBase64Command(String text) {
        String base64 = Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
        return "am broadcast -a ADB_INPUT_B64 --es msg " + shellQuote(base64);
    }

    /** 清空当前输入框（ADBKeyboard 提供）。 */
    public static String clearCommand() {
        return "am broadcast -a ADB_CLEAR_TEXT";
    }

    /** 单个按键：KEYCODE_BACK / HOME / DPAD_CENTER / ENTER ... */
    public static String keyEventCommand(String keyName) {
        return "input keyevent " + keyName;
    }

    /**
     * 发送一段文字。useIme=true 时整段走 base64 广播（支持中文），
     * 否则按行 input text。
     */
    public static String send(AdbConnection connection, String text, boolean useIme)
        throws IOException {
        if (text == null || text.isEmpty()) throw new IOException("没有要发送的文字");
        String command = useIme ? inputBase64Command(text) : inputTextCommand(text);
        return connection.exec(command, 30_000).trim();
    }

    /** 电视上装没装 ADBKeyboard。 */
    public static boolean isImeInstalled(AdbConnection connection) throws IOException {
        String output = connection.exec("pm list packages " + IME_PACKAGE, 20_000);
        return output.contains("package:" + IME_PACKAGE);
    }

    /** 当前默认输入法是不是 ADBKeyboard。 */
    public static String currentIme(AdbConnection connection) throws IOException {
        String output = connection.exec("settings get secure default_input_method", 20_000);
        return output.trim();
    }

    /** 记下电视原来的输入法，便于之后恢复。 */
    public static String installedImeList(AdbConnection connection) throws IOException {
        return connection.exec("ime list -s", 20_000).trim();
    }

    public static String shellQuote(String value) {
        if (value.matches("[A-Za-z0-9._/:=+@-]+")) return value;
        return "'" + value.replace("'", "'\\''") + "'";
    }
}
