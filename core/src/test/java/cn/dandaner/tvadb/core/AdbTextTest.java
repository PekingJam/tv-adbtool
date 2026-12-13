package cn.dandaner.tvadb.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import cn.dandaner.tvadb.core.adb.AdbKey;

public class AdbTextTest {
    @Test
    public void plainAsciiDetection() {
        assertTrue(AdbText.isPlainAscii("hello world 123"));
        assertTrue(AdbText.isPlainAscii("line1\nline2"));
        assertFalse(AdbText.isPlainAscii("中文"));
        assertFalse(AdbText.isPlainAscii("café"));
        assertFalse(AdbText.isPlainAscii("😀"));
    }

    @Test
    public void singleLineEscaping() {
        assertEquals("input text hello", AdbText.inputTextCommand("hello"));
        assertEquals("input text 'hello%sworld'", AdbText.inputTextCommand("hello world"));
        assertEquals("input text 'it'\\''s'", AdbText.inputTextCommand("it's"));
        assertEquals("input text 'a|b&c;d$e'", AdbText.inputTextCommand("a|b&c;d$e"));
    }

    @Test
    public void multilineBecomesEnterKey() {
        assertEquals("input text a; input keyevent 66; input text b",
            AdbText.inputTextCommand("a\nb"));
        assertEquals("input text a; input keyevent 66", AdbText.inputTextCommand("a\n"));
    }

    @Test
    public void base64CommandCarriesUtf8() {
        String command = AdbText.inputBase64Command("你好");
        assertTrue(command.startsWith("am broadcast -a ADB_INPUT_B64 --es msg "));
        // 5L2g5aW9 = UTF-8("你好")
        assertTrue(command.contains("5L2g5aW9"));
    }

    @Test
    public void addressParsing() {
        var a = AdbAddress.parse("192.168.0.123");
        assertEquals("192.168.0.123", a.host);
        assertEquals(5555, a.port);
        var b = AdbAddress.parse(" tv-box.local:6000 ");
        assertEquals("tv-box.local", b.host);
        assertEquals(6000, b.port);
        try {
            AdbAddress.parse("1.2.3.4:99999");
            fail("端口应该被拒绝");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void adbKeyEncodesAndroidPublicKeyFormat() throws Exception {
        var key = AdbKey.generate();
        byte[] blob = java.util.Base64.getDecoder().decode(key.publicKeyString().split(" ")[0]);

        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(blob)
            .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int words = buffer.getInt();
        buffer.getInt(); // n0inv
        assertEquals(64, words); // 2048 位 = 64 个 32 位字
        assertEquals(blob.length, 4 + 4 + words * 4 + words * 4 + 4);

        byte[] modulusLe = new byte[words * 4];
        buffer.get(modulusLe);
        byte[] modulusBe = new byte[modulusLe.length];
        for (int i = 0; i < modulusLe.length; i++) {
            modulusBe[i] = modulusLe[modulusLe.length - 1 - i];
        }
        var modulus = new java.math.BigInteger(1, modulusBe);
        var crt = (java.security.interfaces.RSAPrivateCrtKey)
            java.security.KeyFactory.getInstance("RSA")
                .generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(key.pkcs8()));
        assertEquals(crt.getModulus(), modulus);
        buffer.position(buffer.position() + words * 4); // rr
        assertEquals(65537, buffer.getInt());
        assertTrue(key.publicKeyString().endsWith(" tvhelper@android"));
    }

    @Test
    public void signatureFollowsAdbScheme() throws Exception {
        var key = AdbKey.generate();
        var token = new byte[20];
        for (int i = 0; i < token.length; i++) token[i] = (byte) i;
        byte[] signature = key.sign(token);
        assertEquals("2048 位密钥的签名长度", 256, signature.length);

        var crt = (java.security.interfaces.RSAPrivateCrtKey)
            java.security.KeyFactory.getInstance("RSA")
                .generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(key.pkcs8()));
        var recovered = new java.math.BigInteger(1, signature)
            .modPow(crt.getPublicExponent(), crt.getModulus()).toByteArray();

        // 去掉 BigInteger 的符号位，补齐到密钥长度
        int offset = recovered.length == 257 ? 1 : 0;
        var block = new byte[256];
        System.arraycopy(recovered, offset, block, 256 - (recovered.length - offset), recovered.length - offset);

        assertEquals("PKCS#1 v1.5 签名块前缀", 0x00, block[0] & 0xFF);
        assertEquals(0x01, block[1] & 0xFF);
        assertEquals("0xFF 填充之后是 0x00 分隔符", 0x00, block[220] & 0xFF);

        // 关键点：adbd 把 token 本身当摘要，不再做一次 SHA-1
        var tail = java.util.Arrays.copyOfRange(block, 256 - 20, 256);
        org.junit.Assert.assertArrayEquals(token, tail);
        var prefix = java.util.Arrays.copyOfRange(block, 256 - 20 - 15, 256 - 20);
        assertEquals(java.util.HexFormat.of().formatHex(new byte[]{0x30, 0x21, 0x30, 0x09, 0x06,
            0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14}),
            java.util.HexFormat.of().formatHex(prefix));
    }
}
