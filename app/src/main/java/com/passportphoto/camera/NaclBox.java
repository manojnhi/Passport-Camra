package com.passportphoto.camera;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * NaCl crypto_box (curve25519 + xsalsa20 + poly1305), byte-for-byte compatible with TweetNaCl (nacl.box).
 * Used for OFFLINE mode: the shop PC page opens the packet with nacl.box.open(). No external library needed.
 *
 * Packet layout (v3, same as the phone web page):  [3][ephemeral public key 32][nonce 24][box( [4-byte meta length][meta JSON][jpeg bytes] )]
 */
final class NaclBox {
    private NaclBox() {}

    private static final SecureRandom RNG = new SecureRandom();
    private static final BigInteger P25519 = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19));
    private static final BigInteger A24 = BigInteger.valueOf(121665);
    private static final BigInteger P1305 = BigInteger.ONE.shiftLeft(130).subtract(BigInteger.valueOf(5));
    private static final byte[] SIGMA = "expand 32-byte k".getBytes(StandardCharsets.US_ASCII);

    // ---------------- curve25519 (X25519, RFC 7748) ----------------

    private static BigInteger leToBig(byte[] b, int off, int len) {
        byte[] be = new byte[len];
        for (int i = 0; i < len; i++) be[len - 1 - i] = b[off + i];
        return new BigInteger(1, be);
    }

    private static byte[] bigToLe(BigInteger v, int len) {
        byte[] out = new byte[len];
        byte[] be = v.toByteArray();
        for (int i = 0; i < len && i < be.length; i++) out[i] = be[be.length - 1 - i];
        return out;
    }

    static byte[] scalarMult(byte[] scalar, byte[] point) {
        byte[] k = scalar.clone();
        k[0] &= (byte) 248;
        k[31] &= (byte) 127;
        k[31] |= (byte) 64;
        byte[] u = point.clone();
        u[31] &= (byte) 127;
        BigInteger x1 = leToBig(u, 0, 32).mod(P25519);
        BigInteger x2 = BigInteger.ONE, z2 = BigInteger.ZERO, x3 = x1, z3 = BigInteger.ONE;
        int swap = 0;
        for (int t = 254; t >= 0; t--) {
            int kt = (k[t >>> 3] >>> (t & 7)) & 1;
            swap ^= kt;
            if (swap == 1) {
                BigInteger tmp = x2; x2 = x3; x3 = tmp;
                tmp = z2; z2 = z3; z3 = tmp;
            }
            swap = kt;
            BigInteger a = x2.add(z2).mod(P25519);
            BigInteger aa = a.multiply(a).mod(P25519);
            BigInteger b = x2.subtract(z2).mod(P25519);
            BigInteger bb = b.multiply(b).mod(P25519);
            BigInteger e = aa.subtract(bb).mod(P25519);
            BigInteger c = x3.add(z3).mod(P25519);
            BigInteger d = x3.subtract(z3).mod(P25519);
            BigInteger da = d.multiply(a).mod(P25519);
            BigInteger cb = c.multiply(b).mod(P25519);
            BigInteger s = da.add(cb).mod(P25519);
            BigInteger df = da.subtract(cb).mod(P25519);
            x3 = s.multiply(s).mod(P25519);
            z3 = x1.multiply(df.multiply(df).mod(P25519)).mod(P25519);
            x2 = aa.multiply(bb).mod(P25519);
            z2 = e.multiply(aa.add(A24.multiply(e)).mod(P25519)).mod(P25519);
        }
        if (swap == 1) {
            BigInteger tmp = x2; x2 = x3; x3 = tmp;
            tmp = z2; z2 = z3; z3 = tmp;
        }
        BigInteger res = x2.multiply(z2.modPow(P25519.subtract(BigInteger.valueOf(2)), P25519)).mod(P25519);
        return bigToLe(res, 32);
    }

    static byte[] publicFromSecret(byte[] secret) {
        byte[] base = new byte[32];
        base[0] = 9;
        return scalarMult(secret, base);
    }

    // ---------------- salsa20 / hsalsa20 / xsalsa20 ----------------

    private static int rotl(int v, int c) { return (v << c) | (v >>> (32 - c)); }

    private static int ld32(byte[] b, int o) {
        return (b[o] & 0xff) | ((b[o + 1] & 0xff) << 8) | ((b[o + 2] & 0xff) << 16) | ((b[o + 3] & 0xff) << 24);
    }

    private static void st32(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >>> 8); b[o + 2] = (byte) (v >>> 16); b[o + 3] = (byte) (v >>> 24);
    }

    /** Runs the 20 salsa rounds. in16 = 16 bytes (nonce+counter), key = 32 bytes. Returns the 16 state words after the rounds (before the final add), and the initial words in j. */
    private static int[] rounds(byte[] in16, byte[] key, int[] jOut) {
        int[] j = new int[16];
        j[0] = ld32(SIGMA, 0);
        j[1] = ld32(key, 0); j[2] = ld32(key, 4); j[3] = ld32(key, 8); j[4] = ld32(key, 12);
        j[5] = ld32(SIGMA, 4);
        j[6] = ld32(in16, 0); j[7] = ld32(in16, 4); j[8] = ld32(in16, 8); j[9] = ld32(in16, 12);
        j[10] = ld32(SIGMA, 8);
        j[11] = ld32(key, 16); j[12] = ld32(key, 20); j[13] = ld32(key, 24); j[14] = ld32(key, 28);
        j[15] = ld32(SIGMA, 12);
        int x0 = j[0], x1 = j[1], x2 = j[2], x3 = j[3], x4 = j[4], x5 = j[5], x6 = j[6], x7 = j[7];
        int x8 = j[8], x9 = j[9], x10 = j[10], x11 = j[11], x12 = j[12], x13 = j[13], x14 = j[14], x15 = j[15];
        for (int i = 0; i < 20; i += 2) {
            x4 ^= rotl(x0 + x12, 7);  x8 ^= rotl(x4 + x0, 9);   x12 ^= rotl(x8 + x4, 13);  x0 ^= rotl(x12 + x8, 18);
            x9 ^= rotl(x5 + x1, 7);   x13 ^= rotl(x9 + x5, 9);  x1 ^= rotl(x13 + x9, 13);  x5 ^= rotl(x1 + x13, 18);
            x14 ^= rotl(x10 + x6, 7); x2 ^= rotl(x14 + x10, 9); x6 ^= rotl(x2 + x14, 13);  x10 ^= rotl(x6 + x2, 18);
            x3 ^= rotl(x15 + x11, 7); x7 ^= rotl(x3 + x15, 9);  x11 ^= rotl(x7 + x3, 13);  x15 ^= rotl(x11 + x7, 18);
            x1 ^= rotl(x0 + x3, 7);   x2 ^= rotl(x1 + x0, 9);   x3 ^= rotl(x2 + x1, 13);   x0 ^= rotl(x3 + x2, 18);
            x6 ^= rotl(x5 + x4, 7);   x7 ^= rotl(x6 + x5, 9);   x4 ^= rotl(x7 + x6, 13);   x5 ^= rotl(x4 + x7, 18);
            x11 ^= rotl(x10 + x9, 7); x8 ^= rotl(x11 + x10, 9); x9 ^= rotl(x8 + x11, 13);  x10 ^= rotl(x9 + x8, 18);
            x12 ^= rotl(x15 + x14, 7); x13 ^= rotl(x12 + x15, 9); x14 ^= rotl(x13 + x12, 13); x15 ^= rotl(x14 + x13, 18);
        }
        System.arraycopy(j, 0, jOut, 0, 16);
        return new int[]{x0, x1, x2, x3, x4, x5, x6, x7, x8, x9, x10, x11, x12, x13, x14, x15};
    }

    private static byte[] hsalsa20(byte[] in16, byte[] key) {
        int[] x = rounds(in16, key, new int[16]);
        byte[] out = new byte[32];
        st32(out, 0, x[0]); st32(out, 4, x[5]); st32(out, 8, x[10]); st32(out, 12, x[15]);
        st32(out, 16, x[6]); st32(out, 20, x[7]); st32(out, 24, x[8]); st32(out, 28, x[9]);
        return out;
    }

    private static void salsaBlock(byte[] out64, byte[] in16, byte[] key) {
        int[] j = new int[16];
        int[] x = rounds(in16, key, j);
        for (int i = 0; i < 16; i++) st32(out64, 4 * i, x[i] + j[i]);
    }

    // ---------------- poly1305 ----------------

    private static byte[] poly1305(byte[] msg, int len, byte[] key32) {
        byte[] rb = new byte[16];
        System.arraycopy(key32, 0, rb, 0, 16);
        rb[3] &= 15; rb[7] &= 15; rb[11] &= 15; rb[15] &= 15;
        rb[4] &= (byte) 252; rb[8] &= (byte) 252; rb[12] &= (byte) 252;
        BigInteger r = leToBig(rb, 0, 16);
        BigInteger s = leToBig(key32, 16, 16);
        BigInteger acc = BigInteger.ZERO;
        for (int off = 0; off < len; off += 16) {
            int n = Math.min(16, len - off);
            byte[] blk = new byte[n + 1];
            for (int i = 0; i < n; i++) blk[n - i] = msg[off + i];   // big-endian with a leading 1 appended above the data
            blk[0] = 1;
            acc = acc.add(new BigInteger(1, blk)).multiply(r).mod(P1305);
        }
        acc = acc.add(s).mod(BigInteger.ONE.shiftLeft(128));
        return bigToLe(acc, 16);
    }

    // ---------------- crypto_box ----------------

    /** nacl.box(message, nonce24, theirPublic32, mySecret32) -> 16-byte tag + ciphertext */
    static byte[] box(byte[] msg, byte[] nonce24, byte[] theirPublic, byte[] mySecret) {
        byte[] shared = scalarMult(mySecret, theirPublic);
        byte[] k = hsalsa20(new byte[16], shared);
        byte[] subkey = hsalsa20(java.util.Arrays.copyOfRange(nonce24, 0, 16), k);
        byte[] in16 = new byte[16];
        System.arraycopy(nonce24, 16, in16, 0, 8);
        byte[] block = new byte[64];
        long counter = 0;
        st32(in16, 8, 0); st32(in16, 12, 0);
        salsaBlock(block, in16, subkey);
        byte[] polyKey = java.util.Arrays.copyOfRange(block, 0, 32);
        byte[] ct = new byte[msg.length];
        int pos = 0, bi = 32;
        while (pos < msg.length) {
            if (bi == 64) {
                counter++;
                st32(in16, 8, (int) counter); st32(in16, 12, (int) (counter >>> 32));
                salsaBlock(block, in16, subkey);
                bi = 0;
            }
            ct[pos] = (byte) (msg[pos] ^ block[bi]);
            pos++; bi++;
        }
        byte[] tag = poly1305(ct, ct.length, polyKey);
        byte[] out = new byte[16 + ct.length];
        System.arraycopy(tag, 0, out, 0, 16);
        System.arraycopy(ct, 0, out, 16, ct.length);
        return out;
    }

    /** Builds the packet the shop PC opens: [3][eph pub 32][nonce 24][box(len4 + meta + bytes)] */
    static byte[] sealLan(byte[] pcPublic32, String metaJson, byte[] bytes) {
        if (pcPublic32 == null || pcPublic32.length != 32) throw new IllegalArgumentException("bad PC key");
        byte[] meta = metaJson.getBytes(StandardCharsets.UTF_8);
        if (meta.length > 4096) throw new IllegalArgumentException("meta too large");
        byte[] plain = new byte[4 + meta.length + bytes.length];
        plain[0] = (byte) (meta.length >>> 24); plain[1] = (byte) (meta.length >>> 16);
        plain[2] = (byte) (meta.length >>> 8);  plain[3] = (byte) meta.length;
        System.arraycopy(meta, 0, plain, 4, meta.length);
        System.arraycopy(bytes, 0, plain, 4 + meta.length, bytes.length);
        byte[] sec = new byte[32];
        RNG.nextBytes(sec);
        byte[] pub = publicFromSecret(sec);
        byte[] nonce = new byte[24];
        RNG.nextBytes(nonce);
        byte[] ct = box(plain, nonce, pcPublic32, sec);
        byte[] out = new byte[1 + 32 + 24 + ct.length];
        out[0] = 3;
        System.arraycopy(pub, 0, out, 1, 32);
        System.arraycopy(nonce, 0, out, 33, 24);
        System.arraycopy(ct, 0, out, 57, ct.length);
        return out;
    }
}
