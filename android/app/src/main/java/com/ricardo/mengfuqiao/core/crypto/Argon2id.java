package com.ricardo.mengfuqiao.core.crypto;

import java.util.Arrays;

/**
 * Argon2id (version 0x13) in pure Java, with no third-party dependencies.
 *
 * <p>Implements RFC 9106 Argon2id including BLAKE2b, the variable-length
 * hash function H', the Argon2 compression function G, and both
 * data-independent addressing (first half of the first pass) and
 * data-dependent addressing (everything else).</p>
 *
 * <p>Only APIs available since long before Android API 24 are used.
 * Filling is single-threaded: {@code parallelism} lanes are filled
 * sequentially slice by slice, which yields exactly the same result as
 * parallel filling because lanes only reference other lanes' blocks from
 * earlier slices (the Argon2 synchronization points).</p>
 *
 * <p>The caller retains ownership of {@code password} and {@code salt};
 * they are not modified. Callers should wipe their own password copy when
 * done. All intermediate state owned by this class (memory blocks, H0,
 * address blocks, BLAKE2b state) is wiped before returning.</p>
 */
public final class Argon2id {

    private static final int VERSION = 0x13;
    private static final int TYPE_ID = 2;
    private static final int SYNC_POINTS = 4;
    private static final int BLOCK_WORDS = 128;          // 1024-byte block
    private static final int BLOCK_BYTES = 1024;
    private static final int MAX_PARALLELISM = (1 << 24) - 1;
    private static final int MAX_OUTPUT_LENGTH = 1 << 20;

    private Argon2id() {
    }

    /**
     * Derives a key with Argon2id.
     *
     * @param password     password bytes (may be empty, must not be null)
     * @param salt         salt bytes, at least 8 bytes (16+ recommended)
     * @param memoryKiB    memory cost in kibibytes; must be at least
     *                     {@code 8 * parallelism}. The value actually used
     *                     is rounded down to a multiple of
     *                     {@code 4 * parallelism}, as in the reference.
     * @param iterations   time cost (passes), at least 1
     * @param parallelism  number of lanes, at least 1
     * @param outputLength output length in bytes, at least 4
     * @return the derived key, {@code outputLength} bytes
     * @throws IllegalArgumentException if a parameter is out of range
     * @throws OutOfMemoryError         if the memory cost cannot be allocated
     */
    public static byte[] hash(byte[] password, byte[] salt, int memoryKiB,
                              int iterations, int parallelism,
                              int outputLength) {
        if (password == null) {
            throw new IllegalArgumentException("password must not be null");
        }
        if (salt == null) {
            throw new IllegalArgumentException("salt must not be null");
        }
        if (salt.length < 8) {
            throw new IllegalArgumentException("salt must be at least 8 bytes");
        }
        if (iterations < 1) {
            throw new IllegalArgumentException("iterations must be at least 1");
        }
        if (parallelism < 1 || parallelism > MAX_PARALLELISM) {
            throw new IllegalArgumentException(
                    "parallelism must be between 1 and " + MAX_PARALLELISM);
        }
        if (memoryKiB < 8L * parallelism) {
            throw new IllegalArgumentException(
                    "memoryKiB must be at least 8 * parallelism");
        }
        if (outputLength < 4 || outputLength > MAX_OUTPUT_LENGTH) {
            throw new IllegalArgumentException(
                    "outputLength must be between 4 and " + MAX_OUTPUT_LENGTH);
        }

        int segmentLength = memoryKiB / (SYNC_POINTS * parallelism);
        long memoryBlocksLong = (long) segmentLength * SYNC_POINTS * parallelism;
        int laneLength = segmentLength * SYNC_POINTS;
        if (memoryBlocksLong > Integer.MAX_VALUE / BLOCK_WORDS) {
            throw new IllegalArgumentException("memoryKiB is too large");
        }
        int memoryBlocks = (int) memoryBlocksLong;

        long[] memory = null;
        long[] blockR = new long[BLOCK_WORDS];
        long[] blockZ = new long[BLOCK_WORDS];
        long[] zeroBlock = new long[BLOCK_WORDS];
        long[] inputBlock = new long[BLOCK_WORDS];
        long[] addressBlock = new long[BLOCK_WORDS];
        long[] addressTmp = new long[BLOCK_WORDS];
        byte[] h0 = null;
        byte[] finalBytes = null;
        try {
            // H0 = BLAKE2b-512(p || outLen || m || t || v || type ||
            //                  len(pwd) || pwd || len(salt) || salt ||
            //                  len(secret)=0 || len(ad)=0), all LE32.
            // Note: the memory cost encoded here is the requested
            // memoryKiB, not the rounded-down block count.
            Blake2b blake = new Blake2b(64);
            blake.updateIntLE(parallelism);
            blake.updateIntLE(outputLength);
            blake.updateIntLE(memoryKiB);
            blake.updateIntLE(iterations);
            blake.updateIntLE(VERSION);
            blake.updateIntLE(TYPE_ID);
            blake.updateIntLE(password.length);
            blake.update(password, 0, password.length);
            blake.updateIntLE(salt.length);
            blake.update(salt, 0, salt.length);
            blake.updateIntLE(0); // secret key length
            blake.updateIntLE(0); // associated data length
            h0 = blake.digest();

            memory = new long[memoryBlocks * BLOCK_WORDS];

            // First two blocks of every lane:
            // B[i][0] = H'(1024, H0 || LE32(0) || LE32(i))
            // B[i][1] = H'(1024, H0 || LE32(1) || LE32(i))
            byte[] seed = new byte[64 + 8];
            try {
                System.arraycopy(h0, 0, seed, 0, 64);
                for (int lane = 0; lane < parallelism; lane++) {
                    for (int i = 0; i < 2; i++) {
                        putIntLE(seed, 64, i);
                        putIntLE(seed, 68, lane);
                        byte[] blockBytes = hashLong(seed, BLOCK_BYTES);
                        try {
                            int offset = (lane * laneLength + i) * BLOCK_WORDS;
                            for (int w = 0; w < BLOCK_WORDS; w++) {
                                memory[offset + w] = getLongLE(blockBytes, w * 8);
                            }
                        } finally {
                            Arrays.fill(blockBytes, (byte) 0);
                        }
                    }
                }
            } finally {
                Arrays.fill(seed, (byte) 0);
            }

            for (int pass = 0; pass < iterations; pass++) {
                for (int slice = 0; slice < SYNC_POINTS; slice++) {
                    for (int lane = 0; lane < parallelism; lane++) {
                        fillSegment(memory, pass, lane, slice, segmentLength,
                                laneLength, parallelism, iterations,
                                memoryBlocks, blockR, blockZ, zeroBlock,
                                inputBlock, addressBlock, addressTmp);
                    }
                }
            }

            // Final block: XOR of the last block of every lane.
            int finalOffset = (laneLength - 1) * BLOCK_WORDS;
            for (int lane = 1; lane < parallelism; lane++) {
                int offset = (lane * laneLength + laneLength - 1) * BLOCK_WORDS;
                for (int w = 0; w < BLOCK_WORDS; w++) {
                    memory[finalOffset + w] ^= memory[offset + w];
                }
            }
            finalBytes = new byte[BLOCK_BYTES];
            for (int w = 0; w < BLOCK_WORDS; w++) {
                putLongLE(finalBytes, w * 8, memory[finalOffset + w]);
            }
            return hashLong(finalBytes, outputLength);
        } finally {
            if (memory != null) {
                Arrays.fill(memory, 0L);
            }
            Arrays.fill(blockR, 0L);
            Arrays.fill(blockZ, 0L);
            Arrays.fill(zeroBlock, 0L);
            Arrays.fill(inputBlock, 0L);
            Arrays.fill(addressBlock, 0L);
            Arrays.fill(addressTmp, 0L);
            if (h0 != null) {
                Arrays.fill(h0, (byte) 0);
            }
            if (finalBytes != null) {
                Arrays.fill(finalBytes, (byte) 0);
            }
        }
    }

    private static void fillSegment(long[] memory, int pass, int lane,
                                    int slice, int segmentLength,
                                    int laneLength, int parallelism,
                                    int iterations, int memoryBlocks,
                                    long[] blockR, long[] blockZ,
                                    long[] zeroBlock, long[] inputBlock,
                                    long[] addressBlock, long[] addressTmp) {
        // Argon2id: data-independent addressing only in the first half
        // of the first pass.
        boolean dataIndependent = pass == 0 && slice < SYNC_POINTS / 2;

        int startingIndex = 0;
        if (dataIndependent) {
            Arrays.fill(inputBlock, 0L);
            inputBlock[0] = pass;
            inputBlock[1] = lane;
            inputBlock[2] = slice;
            inputBlock[3] = memoryBlocks;
            inputBlock[4] = iterations;
            inputBlock[5] = TYPE_ID;
            // inputBlock[6] is the address counter, incremented per block.
            if (pass == 0 && slice == 0) {
                startingIndex = 2;
                nextAddresses(zeroBlock, inputBlock, addressBlock, addressTmp,
                        blockR, blockZ);
            }
        } else if (pass == 0 && slice == 0) {
            startingIndex = 2;
        }

        boolean withXor = pass != 0; // version 0x13
        int laneBase = lane * laneLength;

        for (int i = startingIndex; i < segmentLength; i++) {
            int currIndex = laneBase + slice * segmentLength + i;
            int prevIndex = (currIndex % laneLength == 0)
                    ? currIndex + laneLength - 1
                    : currIndex - 1;

            long pseudoRand;
            if (dataIndependent) {
                if (i % BLOCK_WORDS == 0) {
                    nextAddresses(zeroBlock, inputBlock, addressBlock,
                            addressTmp, blockR, blockZ);
                }
                pseudoRand = addressBlock[i % BLOCK_WORDS];
            } else {
                pseudoRand = memory[prevIndex * BLOCK_WORDS];
            }

            int refLane = (pass == 0 && slice == 0)
                    ? lane
                    : (int) ((pseudoRand >>> 32) % parallelism);
            int refIndex = indexAlpha(pass, slice, i, pseudoRand,
                    refLane == lane, segmentLength, laneLength);

            fillBlock(memory, prevIndex * BLOCK_WORDS,
                    memory, (refLane * laneLength + refIndex) * BLOCK_WORDS,
                    memory, currIndex * BLOCK_WORDS, withXor, blockR, blockZ);
        }
    }

    /** Generates the next address block for data-independent addressing. */
    private static void nextAddresses(long[] zeroBlock, long[] inputBlock,
                                      long[] addressBlock, long[] addressTmp,
                                      long[] blockR, long[] blockZ) {
        inputBlock[6]++;
        fillBlock(zeroBlock, 0, inputBlock, 0, addressTmp, 0, false,
                blockR, blockZ);
        fillBlock(zeroBlock, 0, addressTmp, 0, addressBlock, 0, false,
                blockR, blockZ);
    }

    /** Reference block index within its lane, per RFC 9106. */
    private static int indexAlpha(int pass, int slice, int index,
                                  long pseudoRand, boolean sameLane,
                                  int segmentLength, int laneLength) {
        long referenceAreaSize;
        if (pass == 0) {
            if (slice == 0) {
                referenceAreaSize = index - 1L;
            } else if (sameLane) {
                referenceAreaSize = (long) slice * segmentLength + index - 1L;
            } else {
                referenceAreaSize = (long) slice * segmentLength
                        + (index == 0 ? -1L : 0L);
            }
        } else {
            if (sameLane) {
                referenceAreaSize = (long) laneLength - segmentLength + index - 1L;
            } else {
                referenceAreaSize = (long) laneLength - segmentLength
                        + (index == 0 ? -1L : 0L);
            }
        }

        long relativePosition = pseudoRand & 0xFFFFFFFFL;
        relativePosition = (relativePosition * relativePosition) >>> 32;
        relativePosition = referenceAreaSize - 1L
                - ((referenceAreaSize * relativePosition) >>> 32);

        long startPosition = 0;
        if (pass != 0) {
            startPosition = (slice == SYNC_POINTS - 1)
                    ? 0
                    : (long) (slice + 1) * segmentLength;
        }
        return (int) ((startPosition + relativePosition) % laneLength);
    }

    /**
     * Argon2 compression function G. Computes R = prev XOR ref, applies
     * the BLAKE2-based permutation P rowwise then columnwise to get Z,
     * and stores Z XOR R (XORed with the old block when {@code withXor})
     * into {@code curr}.
     */
    private static void fillBlock(long[] prev, int prevOffset,
                                  long[] ref, int refOffset,
                                  long[] curr, int currOffset,
                                  boolean withXor,
                                  long[] blockR, long[] blockZ) {
        for (int i = 0; i < BLOCK_WORDS; i++) {
            long r = prev[prevOffset + i] ^ ref[refOffset + i];
            blockR[i] = r;
            blockZ[i] = r;
        }

        // P on each row of 16 words.
        for (int i = 0; i < 8; i++) {
            int o = i * 16;
            g(blockZ, o, o + 4, o + 8, o + 12);
            g(blockZ, o + 1, o + 5, o + 9, o + 13);
            g(blockZ, o + 2, o + 6, o + 10, o + 14);
            g(blockZ, o + 3, o + 7, o + 11, o + 15);
            g(blockZ, o, o + 5, o + 10, o + 15);
            g(blockZ, o + 1, o + 6, o + 11, o + 12);
            g(blockZ, o + 2, o + 7, o + 8, o + 13);
            g(blockZ, o + 3, o + 4, o + 9, o + 14);
        }
        // P on each column (pairs of words strided by 16).
        for (int i = 0; i < 8; i++) {
            int o = i * 2;
            g(blockZ, o, o + 32, o + 64, o + 96);
            g(blockZ, o + 1, o + 33, o + 65, o + 97);
            g(blockZ, o + 16, o + 48, o + 80, o + 112);
            g(blockZ, o + 17, o + 49, o + 81, o + 113);
            g(blockZ, o, o + 33, o + 80, o + 113);
            g(blockZ, o + 1, o + 48, o + 81, o + 96);
            g(blockZ, o + 16, o + 49, o + 64, o + 97);
            g(blockZ, o + 17, o + 32, o + 65, o + 112);
        }

        for (int i = 0; i < BLOCK_WORDS; i++) {
            long value = blockZ[i] ^ blockR[i];
            if (withXor) {
                value ^= curr[currOffset + i];
            }
            curr[currOffset + i] = value;
        }
    }

    /** Modified BLAKE2 G with the BlaMka multiplication step. */
    private static void g(long[] v, int a, int b, int c, int d) {
        long va = v[a];
        long vb = v[b];
        long vc = v[c];
        long vd = v[d];
        va = fBlaMka(va, vb);
        vd = Long.rotateRight(vd ^ va, 32);
        vc = fBlaMka(vc, vd);
        vb = Long.rotateRight(vb ^ vc, 24);
        va = fBlaMka(va, vb);
        vd = Long.rotateRight(vd ^ va, 16);
        vc = fBlaMka(vc, vd);
        vb = Long.rotateRight(vb ^ vc, 63);
        v[a] = va;
        v[b] = vb;
        v[c] = vc;
        v[d] = vd;
    }

    private static long fBlaMka(long x, long y) {
        return x + y + 2L * (x & 0xFFFFFFFFL) * (y & 0xFFFFFFFFL);
    }

    /**
     * Variable-length hash H' built on BLAKE2b (RFC 9106 section 3.2.2,
     * following the reference construction).
     */
    private static byte[] hashLong(byte[] input, int outputLength) {
        if (outputLength <= 64) {
            Blake2b blake = new Blake2b(outputLength);
            blake.updateIntLE(outputLength);
            blake.update(input, 0, input.length);
            return blake.digest();
        }
        byte[] out = new byte[outputLength];
        byte[] v = null;
        try {
            Blake2b blake = new Blake2b(64);
            blake.updateIntLE(outputLength);
            blake.update(input, 0, input.length);
            v = blake.digest();
            System.arraycopy(v, 0, out, 0, 32);
            int produced = 32;
            while (outputLength - produced > 64) {
                byte[] next = blake2b512(v);
                Arrays.fill(v, (byte) 0);
                v = next;
                System.arraycopy(v, 0, out, produced, 32);
                produced += 32;
            }
            int lastLength = outputLength - produced;
            Blake2b last = new Blake2b(lastLength);
            last.update(v, 0, v.length);
            byte[] lastBytes = last.digest();
            try {
                System.arraycopy(lastBytes, 0, out, produced, lastLength);
            } finally {
                Arrays.fill(lastBytes, (byte) 0);
            }
            return out;
        } catch (RuntimeException | Error e) {
            Arrays.fill(out, (byte) 0);
            throw e;
        } finally {
            if (v != null) {
                Arrays.fill(v, (byte) 0);
            }
        }
    }

    private static byte[] blake2b512(byte[] input) {
        Blake2b blake = new Blake2b(64);
        blake.update(input, 0, input.length);
        return blake.digest();
    }

    private static void putIntLE(byte[] out, int offset, int value) {
        out[offset] = (byte) value;
        out[offset + 1] = (byte) (value >>> 8);
        out[offset + 2] = (byte) (value >>> 16);
        out[offset + 3] = (byte) (value >>> 24);
    }

    private static void putLongLE(byte[] out, int offset, long value) {
        for (int i = 0; i < 8; i++) {
            out[offset + i] = (byte) (value >>> (8 * i));
        }
    }

    private static long getLongLE(byte[] in, int offset) {
        long value = 0;
        for (int i = 7; i >= 0; i--) {
            value = (value << 8) | (in[offset + i] & 0xFFL);
        }
        return value;
    }

    /** BLAKE2b (RFC 7693), unkeyed, streaming. State is wiped on digest. */
    private static final class Blake2b {
        private static final long[] IV = {
                0x6A09E667F3BCC908L, 0xBB67AE8584CAA73BL,
                0x3C6EF372FE94F82BL, 0xA54FF53A5F1D36F1L,
                0x510E527FADE682D1L, 0x9B05688C2B3E6C1FL,
                0x1F83D9ABFB41BD6BL, 0x5BE0CD19137E2179L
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
                {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15},
                {14, 10, 4, 8, 9, 15, 13, 6, 1, 12, 0, 2, 11, 7, 5, 3}
        };

        private final long[] h = new long[8];
        private final byte[] buffer = new byte[128];
        private final int outputLength;
        private int bufferLength;
        private long bytesCompressed;

        Blake2b(int outputLength) {
            this.outputLength = outputLength;
            System.arraycopy(IV, 0, h, 0, 8);
            // Parameter block: digest length, key length 0, fanout 1, depth 1.
            h[0] ^= 0x01010000L ^ outputLength;
        }

        void updateIntLE(int value) {
            byte[] tmp = new byte[4];
            putIntLE(tmp, 0, value);
            update(tmp, 0, 4);
        }

        void update(byte[] data, int offset, int length) {
            int pos = offset;
            int remaining = length;
            if (bufferLength > 0) {
                int take = Math.min(128 - bufferLength, remaining);
                System.arraycopy(data, pos, buffer, bufferLength, take);
                bufferLength += take;
                pos += take;
                remaining -= take;
                if (bufferLength == 128 && remaining > 0) {
                    bytesCompressed += 128;
                    compress(buffer, 0, bytesCompressed, false);
                    bufferLength = 0;
                }
            }
            while (remaining > 128) {
                bytesCompressed += 128;
                compress(data, pos, bytesCompressed, false);
                pos += 128;
                remaining -= 128;
            }
            if (remaining > 0) {
                System.arraycopy(data, pos, buffer, 0, remaining);
                bufferLength = remaining;
            }
        }

        byte[] digest() {
            try {
                long total = bytesCompressed + bufferLength;
                Arrays.fill(buffer, bufferLength, 128, (byte) 0);
                compress(buffer, 0, total, true);
                byte[] out = new byte[outputLength];
                byte[] full = new byte[64];
                try {
                    for (int i = 0; i < 8; i++) {
                        putLongLE(full, i * 8, h[i]);
                    }
                    System.arraycopy(full, 0, out, 0, outputLength);
                } finally {
                    Arrays.fill(full, (byte) 0);
                }
                return out;
            } finally {
                Arrays.fill(h, 0L);
                Arrays.fill(buffer, (byte) 0);
                bufferLength = 0;
                bytesCompressed = 0;
            }
        }

        private void compress(byte[] block, int offset, long totalBytes,
                              boolean last) {
            long[] m = new long[16];
            long[] v = new long[16];
            try {
                for (int i = 0; i < 16; i++) {
                    m[i] = getLongLE(block, offset + i * 8);
                }
                System.arraycopy(h, 0, v, 0, 8);
                System.arraycopy(IV, 0, v, 8, 8);
                v[12] ^= totalBytes;
                // v[13] ^= totalBytes >>> 64, always zero here.
                if (last) {
                    v[14] = ~v[14];
                }
                for (int round = 0; round < 12; round++) {
                    byte[] s = SIGMA[round];
                    mix(v, 0, 4, 8, 12, m[s[0]], m[s[1]]);
                    mix(v, 1, 5, 9, 13, m[s[2]], m[s[3]]);
                    mix(v, 2, 6, 10, 14, m[s[4]], m[s[5]]);
                    mix(v, 3, 7, 11, 15, m[s[6]], m[s[7]]);
                    mix(v, 0, 5, 10, 15, m[s[8]], m[s[9]]);
                    mix(v, 1, 6, 11, 12, m[s[10]], m[s[11]]);
                    mix(v, 2, 7, 8, 13, m[s[12]], m[s[13]]);
                    mix(v, 3, 4, 9, 14, m[s[14]], m[s[15]]);
                }
                for (int i = 0; i < 8; i++) {
                    h[i] ^= v[i] ^ v[i + 8];
                }
            } finally {
                Arrays.fill(m, 0L);
                Arrays.fill(v, 0L);
            }
        }

        private static void mix(long[] v, int a, int b, int c, int d,
                                long x, long y) {
            long va = v[a] + v[b] + x;
            long vd = Long.rotateRight(v[d] ^ va, 32);
            long vc = v[c] + vd;
            long vb = Long.rotateRight(v[b] ^ vc, 24);
            va = va + vb + y;
            vd = Long.rotateRight(vd ^ va, 16);
            vc = vc + vd;
            vb = Long.rotateRight(vb ^ vc, 63);
            v[a] = va;
            v[b] = vb;
            v[c] = vc;
            v[d] = vd;
        }
    }
}
