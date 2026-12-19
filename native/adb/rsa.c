/*
 * Minimal SHA-1 and Montgomery RSA-2048 for libadb.so.
 *
 * Signs the 20-byte ADB AUTH token with RSASSA-PKCS1-v1_5 SHA-1:
 *   00 01 FF...FF 00 3021300906052b0e03021a05000414 <SHA1(token)>
 * using the embedded ADB private key (ADB_KEY_N/D/RR/N0INV in adb_key.h).
 *
 * Numbers use 32 little-endian 64-bit limbs (2048 bits) and __uint128_t.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
#include "rsa.h"
#include "adb_key.h"

#include <string.h>

#define RSA_LIMBS 32
#define RSA_BYTES 256

/* ---------- SHA-1 ---------- */

static uint32_t rol32(uint32_t x, int n) {
    return (x << n) | (x >> (32 - n));
}

static void sha1_block(uint32_t h[5], const uint8_t block[64]) {
    uint32_t w[80];
    for (int i = 0; i < 16; i++) {
        w[i] = ((uint32_t)block[i * 4] << 24) |
               ((uint32_t)block[i * 4 + 1] << 16) |
               ((uint32_t)block[i * 4 + 2] << 8) |
               (uint32_t)block[i * 4 + 3];
    }
    for (int i = 16; i < 80; i++) {
        w[i] = rol32(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
    }
    uint32_t a = h[0], b = h[1], c = h[2], d = h[3], e = h[4];
    for (int i = 0; i < 80; i++) {
        uint32_t f, k;
        if (i < 20) {
            f = (b & c) | ((~b) & d);
            k = 0x5a827999U;
        } else if (i < 40) {
            f = b ^ c ^ d;
            k = 0x6ed9eba1U;
        } else if (i < 60) {
            f = (b & c) | (b & d) | (c & d);
            k = 0x8f1bbcdcU;
        } else {
            f = b ^ c ^ d;
            k = 0xca62c1d6U;
        }
        uint32_t t = rol32(a, 5) + f + e + k + w[i];
        e = d;
        d = c;
        c = rol32(b, 30);
        b = a;
        a = t;
    }
    h[0] += a;
    h[1] += b;
    h[2] += c;
    h[3] += d;
    h[4] += e;
}

void rsa_sha1(const uint8_t *data, size_t len, uint8_t out[20]) {
    uint32_t h[5] = {
        0x67452301U, 0xefcdab89U, 0x98badcfeU, 0x10325476U, 0xc3d2e1f0U
    };
    size_t off = 0;
    while (len - off >= 64) {
        sha1_block(h, data + off);
        off += 64;
    }
    uint8_t tail[128];
    size_t rem = len - off;
    memset(tail, 0, sizeof(tail));
    if (rem) memcpy(tail, data + off, rem);
    tail[rem] = 0x80;
    size_t total = (rem < 56) ? 64 : 128;
    uint64_t bits = (uint64_t)len * 8;
    for (int i = 0; i < 8; i++) {
        tail[total - 1 - i] = (uint8_t)(bits >> (i * 8));
    }
    sha1_block(h, tail);
    if (total == 128) sha1_block(h, tail + 64);
    for (int i = 0; i < 5; i++) {
        out[i * 4] = (uint8_t)(h[i] >> 24);
        out[i * 4 + 1] = (uint8_t)(h[i] >> 16);
        out[i * 4 + 2] = (uint8_t)(h[i] >> 8);
        out[i * 4 + 3] = (uint8_t)h[i];
    }
}

/* ---------- Montgomery multiplication (CIOS) ---------- */

static void mont_mul(const uint64_t a[RSA_LIMBS], const uint64_t b[RSA_LIMBS],
                     uint64_t r[RSA_LIMBS]) {
    uint64_t t[RSA_LIMBS + 2];
    memset(t, 0, sizeof(t));

    for (int i = 0; i < RSA_LIMBS; i++) {
        __uint128_t carry = 0;
        for (int j = 0; j < RSA_LIMBS; j++) {
            __uint128_t s = (__uint128_t)a[i] * b[j] + t[j] + carry;
            t[j] = (uint64_t)s;
            carry = s >> 64;
        }
        __uint128_t s = (__uint128_t)t[RSA_LIMBS] + (uint64_t)carry;
        t[RSA_LIMBS] = (uint64_t)s;
        t[RSA_LIMBS + 1] = (uint64_t)(s >> 64);

        uint64_t m = t[0] * ADB_KEY_N0INV;
        __uint128_t c = (__uint128_t)m * ADB_KEY_N[0] + t[0];
        carry = c >> 64;
        for (int j = 1; j < RSA_LIMBS; j++) {
            __uint128_t p = (__uint128_t)m * ADB_KEY_N[j] + t[j] + carry;
            t[j - 1] = (uint64_t)p;
            carry = p >> 64;
        }
        __uint128_t p = (__uint128_t)t[RSA_LIMBS] + (uint64_t)carry;
        t[RSA_LIMBS - 1] = (uint64_t)p;
        t[RSA_LIMBS] = t[RSA_LIMBS + 1] + (uint64_t)(p >> 64);
    }

    int ge = (t[RSA_LIMBS] != 0);
    if (!ge) {
        ge = 1;
        for (int i = RSA_LIMBS - 1; i >= 0; i--) {
            if (t[i] > ADB_KEY_N[i]) {
                ge = 1;
                break;
            }
            if (t[i] < ADB_KEY_N[i]) {
                ge = 0;
                break;
            }
        }
    }
    if (ge) {
        uint64_t borrow = 0;
        for (int i = 0; i < RSA_LIMBS; i++) {
            __uint128_t d = (__uint128_t)t[i] - ADB_KEY_N[i] - borrow;
            r[i] = (uint64_t)d;
            borrow = (uint64_t)(d >> 64) & 1;
        }
    } else {
        memcpy(r, t, RSA_LIMBS * sizeof(uint64_t));
    }
}

static void limbs_from_be(const uint8_t in[RSA_BYTES], uint64_t out[RSA_LIMBS]) {
    memset(out, 0, RSA_LIMBS * sizeof(uint64_t));
    for (int i = 0; i < RSA_BYTES; i++) {
        int from_lsb = RSA_BYTES - 1 - i;
        int limb = from_lsb / 8;
        int shift = (from_lsb % 8) * 8;
        out[limb] |= (uint64_t)in[i] << shift;
    }
}

static void limbs_to_be(const uint64_t in[RSA_LIMBS], uint8_t out[RSA_BYTES]) {
    for (int i = 0; i < RSA_BYTES; i++) {
        int from_lsb = RSA_BYTES - 1 - i;
        int limb = from_lsb / 8;
        int shift = (from_lsb % 8) * 8;
        out[i] = (uint8_t)(in[limb] >> shift);
    }
}

int rsa_sign_adb_token(const uint8_t token[20], uint8_t signature[256]) {
    static const uint8_t digest_info_prefix[15] = {
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
        0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
    };
    uint8_t hash[20];
    rsa_sha1(token, 20, hash);

    uint8_t em[RSA_BYTES];
    em[0] = 0x00;
    em[1] = 0x01;
    memset(em + 2, 0xff, 218);
    em[220] = 0x00;
    memcpy(em + 221, digest_info_prefix, sizeof(digest_info_prefix));
    memcpy(em + 236, hash, 20);

    uint64_t m[RSA_LIMBS], base[RSA_LIMBS], acc[RSA_LIMBS], one[RSA_LIMBS];
    limbs_from_be(em, m);
    memset(one, 0, sizeof(one));
    one[0] = 1;

    /* base = m * R mod N (R^2 = ADB_KEY_RR), acc = 1 * R mod N */
    mont_mul(m, ADB_KEY_RR, base);
    mont_mul(one, ADB_KEY_RR, acc);

    for (int limb = RSA_LIMBS - 1; limb >= 0; limb--) {
        for (int bit = 63; bit >= 0; bit--) {
            uint64_t tmp[RSA_LIMBS];
            mont_mul(acc, acc, tmp);
            memcpy(acc, tmp, sizeof(tmp));
            if ((ADB_KEY_D[limb] >> bit) & 1U) {
                mont_mul(acc, base, tmp);
                memcpy(acc, tmp, sizeof(tmp));
            }
        }
    }
    /* acc * 1 * R^-1 mod N */
    mont_mul(acc, one, acc);
    limbs_to_be(acc, signature);
    return 0;
}
