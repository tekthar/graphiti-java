// Copyright 2026, graphiti-java contributors
// Licensed under the Apache License, Version 2.0. See LICENSE.
//
// Ported from graphiti-net's Maintenance/Blake2b.cs (a graphiti-net addition).

package com.tekthar.graphiti.maintenance;

/**
 * Unkeyed BLAKE2b (RFC 7693) with a configurable digest size. The JDK has no BLAKE2b; upstream's MinHash uses
 * Python's {@code hashlib.blake2b(data, digest_size=8)}, so this reproduces it bit for bit.
 */
final class Blake2b {
    private static final int BLOCK_BYTES = 128;

    private static final long[] IV = {
        0x6a09e667f3bcc908L, 0xbb67ae8584caa73bL, 0x3c6ef372fe94f82bL, 0xa54ff53a5f1d36f1L,
        0x510e527fade682d1L, 0x9b05688c2b3e6c1fL, 0x1f83d9abfb41bd6bL, 0x5be0cd19137e2179L,
    };

    private static final byte[][] SIGMA = {
        {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15},
        {14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3},
        {11, 8, 12, 0, 5, 2, 15, 13, 10, 14, 3, 6, 7, 1, 9, 4},
        {7, 9, 3, 1, 13, 12, 11, 14, 2, 6, 5, 10, 4, 0, 15, 8},
        {9, 0, 5, 7, 2, 4, 10, 15, 14, 1, 11, 12, 6, 8, 3, 13},
        {2, 12, 6, 10, 0, 11, 8, 3, 4, 13, 7, 5, 15, 14, 1, 9},
        {12, 5, 1, 15, 14, 13, 4, 10, 0, 7, 6, 3, 9, 2, 8, 11},
        {13, 11, 7, 14, 12, 1, 3, 9, 5, 0, 15, 4, 8, 6, 2, 10},
        {6, 15, 14, 9, 11, 3, 0, 8, 12, 2, 13, 7, 1, 4, 10, 5},
        {10, 2, 8, 4, 7, 6, 1, 5, 15, 11, 9, 14, 3, 12, 13, 0},
    };

    private Blake2b() {
    }

    /** Hashes {@code data} to a digest of {@code digestSize} bytes (1 to 64). */
    static byte[] hash(byte[] data, int digestSize) {
        if (digestSize < 1 || digestSize > 64) {
            throw new IllegalArgumentException("digestSize must be between 1 and 64");
        }
        long[] h = IV.clone();
        h[0] ^= 0x01010000L ^ digestSize;

        // The 128-bit byte counter; inputs here never exceed 2^63 bytes, so the high word stays 0.
        long counter = 0;
        int offset = 0;
        byte[] block = new byte[BLOCK_BYTES];

        // Every full block except the last is compressed as non-final.
        while (data.length - offset > BLOCK_BYTES) {
            counter += BLOCK_BYTES;
            System.arraycopy(data, offset, block, 0, BLOCK_BYTES);
            compress(h, block, counter, false);
            offset += BLOCK_BYTES;
        }

        java.util.Arrays.fill(block, (byte) 0);
        int remaining = data.length - offset;
        System.arraycopy(data, offset, block, 0, remaining);
        counter += remaining;
        compress(h, block, counter, true);

        byte[] output = new byte[64];
        for (int i = 0; i < 8; i++) {
            long v = h[i];
            for (int b = 0; b < 8; b++) {
                output[i * 8 + b] = (byte) (v >>> (8 * b));
            }
        }
        return java.util.Arrays.copyOf(output, digestSize);
    }

    private static void compress(long[] h, byte[] block, long counter, boolean last) {
        long[] m = new long[16];
        for (int i = 0; i < 16; i++) {
            long v = 0;
            for (int b = 7; b >= 0; b--) {
                v = (v << 8) | (block[i * 8 + b] & 0xFFL);
            }
            m[i] = v;
        }

        long[] v = new long[16];
        System.arraycopy(h, 0, v, 0, 8);
        System.arraycopy(IV, 0, v, 8, 8);
        v[12] ^= counter;
        if (last) {
            v[14] = ~v[14];
        }

        for (int round = 0; round < 12; round++) {
            byte[] s = SIGMA[round % 10];
            g(v, 0, 4, 8, 12, m[s[0]], m[s[1]]);
            g(v, 1, 5, 9, 13, m[s[2]], m[s[3]]);
            g(v, 2, 6, 10, 14, m[s[4]], m[s[5]]);
            g(v, 3, 7, 11, 15, m[s[6]], m[s[7]]);
            g(v, 0, 5, 10, 15, m[s[8]], m[s[9]]);
            g(v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
            g(v, 2, 7, 8, 13, m[s[12]], m[s[13]]);
            g(v, 3, 4, 9, 14, m[s[14]], m[s[15]]);
        }

        for (int i = 0; i < 8; i++) {
            h[i] ^= v[i] ^ v[i + 8];
        }
    }

    private static void g(long[] v, int a, int b, int c, int d, long x, long y) {
        v[a] = v[a] + v[b] + x;
        v[d] = Long.rotateRight(v[d] ^ v[a], 32);
        v[c] += v[d];
        v[b] = Long.rotateRight(v[b] ^ v[c], 24);
        v[a] = v[a] + v[b] + y;
        v[d] = Long.rotateRight(v[d] ^ v[a], 16);
        v[c] += v[d];
        v[b] = Long.rotateRight(v[b] ^ v[c], 63);
    }
}
