/*
 * Minimal SHA-1 and RSA-2048 PKCS#1 v1.5 signing for the self-contained ADB
 * host (libadb.so).  The key is embedded in adb_key.h.
 *
 * SPDX-License-Identifier: GPL-2.0-or-later
 */
#ifndef ADB_RSA_H
#define ADB_RSA_H

#include <stddef.h>
#include <stdint.h>

void rsa_sha1(const uint8_t *data, size_t len, uint8_t out[20]);

/* Sign a 20-byte ADB AUTH token with SHA-1 / PKCS#1 v1.5 (256-byte output). */
int rsa_sign_adb_token(const uint8_t token[20], uint8_t signature[256]);

#endif
