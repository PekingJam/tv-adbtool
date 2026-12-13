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
    public void signatureVerifiesAgainstPublicKey() throws Exception {
        var key = AdbKey.generate();
        var token = new byte[20];
        for (int i = 0; i < token.length; i++) token[i] = (byte) i;
        byte[] signature = key.sign(token);

        var crt = (java.security.interfaces.RSAPrivateCrtKey)
            java.security.KeyFactory.getInstance("RSA")
                .generatePrivate(new java.security.spec.PKCS8EncodedKeySpec(key.pkcs8()));
        var publicKey = java.security.KeyFactory.getInstance("RSA").generatePublic(
            new java.security.spec.RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
        var verifier = java.security.Signature.getInstance("SHA1withRSA");
        verifier.initVerify(publicKey);
        verifier.update(token);
        assertTrue(verifier.verify(signature));
    }
}
