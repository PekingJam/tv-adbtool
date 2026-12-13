package cn.dandaner.tvadb.core.adb;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * adb 认证用的 RSA 密钥。私钥只存 PKCS#8，公钥按 adbd 认的
 * 「Android RSAPublicKey」二进制格式现算。
 */
public final class AdbKey {
    /** 设备列表里显示成 user@host 的来源。 */
    public static final String IDENTITY = "tvhelper@android";

    /** SHA-1 DigestInfo 前缀：30 21 30 09 06 05 2b 0e 03 02 1a 05 00 04 14。 */
    private static final byte[] SHA1_DIGEST_INFO = {
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };

    private final RSAPrivateKey privateKey;
    private final RSAPublicKey publicKey;
    private final byte[] adbPublicKey;

    private AdbKey(RSAPrivateKey privateKey, RSAPublicKey publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
        this.adbPublicKey = encodePublicKey(publicKey);
    }

    public static AdbKey generate() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        return new AdbKey((RSAPrivateKey) pair.getPrivate(), (RSAPublicKey) pair.getPublic());
    }

    /** 从保存的 PKCS#8 私钥恢复；公钥由 CRT 参数推出来。 */
    public static AdbKey fromPkcs8(byte[] encoded) throws Exception {
        var key = KeyFactory.getInstance("RSA")
            .generatePrivate(new PKCS8EncodedKeySpec(encoded));
        var crt = (RSAPrivateCrtKey) key;
        var pub = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(
            new RSAPublicKeySpec(crt.getModulus(), crt.getPublicExponent()));
        return new AdbKey((RSAPrivateKey) key, pub);
    }

    public byte[] pkcs8() {
        return privateKey.getEncoded();
    }

    /** "AAAA... tvhelper@android"，不带结尾 NUL。 */
    public String publicKeyString() {
        return Base64.getEncoder().encodeToString(adbPublicKey) + " " + IDENTITY;
    }

    /** ADB_AUTH_RSAPUBLICKEY 需要以 NUL 结尾的整段字符串。 */
    public byte[] publicKeyPayload() {
        return (publicKeyString() + "\0").getBytes(StandardCharsets.UTF_8);
    }

    /**
     * adb 的认证签名：adbd 端的校验是 <code>RSA_verify(NID_sha1, token, 20, sig, ...)</code>，
     * 也就是把 20 字节 token **当成已经是摘要**，前面拼 SHA-1 的 DigestInfo 再做 RSA 私钥运算。
     * 所以不能用 JCA 的 "SHA1withRSA"（那会先对 token 再做一次 SHA-1，adbd 永远验不过，
     * 表现就是每次连接都重新弹授权框）。
     */
    public byte[] sign(byte[] token) throws Exception {
        byte[] digestInfo = new byte[SHA1_DIGEST_INFO.length + token.length];
        System.arraycopy(SHA1_DIGEST_INFO, 0, digestInfo, 0, SHA1_DIGEST_INFO.length);
        System.arraycopy(token, 0, digestInfo, SHA1_DIGEST_INFO.length, token.length);

        var modulus = privateKey.getModulus();
        int size = (modulus.bitLength() + 7) / 8;
        int padding = size - digestInfo.length - 3;
        if (padding < 8) throw new IllegalStateException("RSA 密钥太短");

        var block = new byte[size];
        block[0] = 0x00;
        block[1] = 0x01;
        Arrays.fill(block, 2, 2 + padding, (byte) 0xFF);
        block[2 + padding] = 0x00;
        System.arraycopy(digestInfo, 0, block, 3 + padding, digestInfo.length);

        var message = new BigInteger(1, block);
        var signed = message.modPow(privateKey.getPrivateExponent(), modulus).toByteArray();
        var output = new byte[size];
        if (signed.length > size) {
            // BigInteger 会多带一个 0x00 符号位
            System.arraycopy(signed, signed.length - size, output, 0, size);
        } else {
            System.arraycopy(signed, 0, output, size - signed.length, signed.length);
        }
        return output;
    }

    /** 见 system/core/libcrypto_utils/android_pubkey.c 的 RSA 公钥结构。 */
    private static byte[] encodePublicKey(RSAPublicKey key) {
        BigInteger modulus = key.getModulus();
        BigInteger exponent = key.getPublicExponent();
        int length = (modulus.bitLength() + 7) / 8;
        int words = length / 4;

        long two32 = 1L << 32;
        BigInteger inverse = modulus.mod(BigInteger.valueOf(two32))
            .modInverse(BigInteger.valueOf(two32));
        int n0inv = (int) (two32 - inverse.longValue());
        BigInteger rr = BigInteger.ONE.shiftLeft(64 * words).mod(modulus);

        var buffer = ByteBuffer.allocate(4 + 4 + length + length + 4)
            .order(ByteOrder.LITTLE_ENDIAN);
        // 长度字段的单位是 32 位字，不是字节
        buffer.putInt(words);
        buffer.putInt(n0inv);
        buffer.put(toLittleEndian(modulus, length));
        buffer.put(toLittleEndian(rr, length));
        buffer.putInt(exponent.intValueExact());
        return buffer.array();
    }

    private static byte[] toLittleEndian(BigInteger value, int length) {
        byte[] bigEndian = value.toByteArray();
        byte[] littleEndian = new byte[length];
        for (int i = 0; i < length; i++) {
            int j = bigEndian.length - 1 - i;
            littleEndian[i] = j >= 0 ? bigEndian[j] : 0;
        }
        return littleEndian;
    }
}
