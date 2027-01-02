/*
 * Copyright 2026 Alterego Contributors
 * Clean-room QTTS0001 header validator matching keanji-x/bellbird (Apache-2.0).
 * Pinned upstream: https://github.com/keanji-x/bellbird @ d2a389d317dc7f3f4a6c4e63f7033520f82bb60f
 */
package com.example.data.tts

import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

data class BellbirdPackHeader(
    val version: Int,
    val flags: Int,
    val fingerprintHex: String
)

sealed interface PackValidationResult {
    data class Valid(val header: BellbirdPackHeader) : PackValidationResult
    data class Invalid(val reason: String) : PackValidationResult
}

object BellbirdPackValidator {
    val QTTS_MAGIC: ByteArray = "QTTS0001".toByteArray(Charsets.US_ASCII)
    const val QTTS_VERSION: Int = 1
    const val QTTS_HEADER_LEN: Int = 128

    private const val OFFSET_VERSION = 8
    private const val OFFSET_FLAGS = 12
    private const val OFFSET_FINGERPRINT = 16
    private const val FINGERPRINT_LEN = 16
    private const val OFFSET_CRC32 = 100

    fun validateBytes(headerBytes: ByteArray, totalFileLength: Long): PackValidationResult {
        if (totalFileLength < QTTS_HEADER_LEN.toLong() || headerBytes.size < QTTS_HEADER_LEN) {
            return PackValidationResult.Invalid("Pack header truncated (< $QTTS_HEADER_LEN bytes)")
        }
        for (i in QTTS_MAGIC.indices) {
            if (headerBytes[i] != QTTS_MAGIC[i]) {
                return PackValidationResult.Invalid("Invalid QTTS magic header")
            }
        }
        val buf = ByteBuffer.wrap(headerBytes, 0, QTTS_HEADER_LEN).order(ByteOrder.LITTLE_ENDIAN)
        val version = buf.getInt(OFFSET_VERSION)
        if (version != QTTS_VERSION) {
            return PackValidationResult.Invalid("Unsupported QTTS version: $version")
        }
        val flags = buf.getInt(OFFSET_FLAGS)
        val expectedCrc = buf.getInt(OFFSET_CRC32).toLong() and 0xFFFF_FFFFL
        val crc = CRC32()
        crc.update(headerBytes, 0, OFFSET_CRC32)
        val actualCrc = crc.value and 0xFFFF_FFFFL
        if (actualCrc != expectedCrc) {
            return PackValidationResult.Invalid("QTTS header CRC32 mismatch")
        }
        val fingerprintHex = buildString(FINGERPRINT_LEN * 2) {
            for (i in OFFSET_FINGERPRINT until (OFFSET_FINGERPRINT + FINGERPRINT_LEN)) {
                val b = headerBytes[i].toInt() and 0xFF
                append(HEX_CHARS[b ushr 4])
                append(HEX_CHARS[b and 0x0F])
            }
        }
        return PackValidationResult.Valid(
            BellbirdPackHeader(
                version = version,
                flags = flags,
                fingerprintHex = fingerprintHex
            )
        )
    }

    fun validateFile(file: File): PackValidationResult {
        if (!file.isFile) {
            return PackValidationResult.Invalid("Pack file does not exist")
        }
        val totalLen = file.length()
        if (totalLen < QTTS_HEADER_LEN.toLong()) {
            return PackValidationResult.Invalid("Pack file smaller than $QTTS_HEADER_LEN bytes")
        }
        val header = ByteArray(QTTS_HEADER_LEN)
        return try {
            FileInputStream(file).use { input ->
                var readTotal = 0
                while (readTotal < QTTS_HEADER_LEN) {
                    val n = input.read(header, readTotal, QTTS_HEADER_LEN - readTotal)
                    if (n <= 0) {
                        return PackValidationResult.Invalid("Unexpected EOF reading QTTS header")
                    }
                    readTotal += n
                }
            }
            validateBytes(header, totalLen)
        } catch (e: Exception) {
            PackValidationResult.Invalid("Failed reading pack: ${e::class.simpleName}")
        }
    }

    fun findStagedPack(modelsDir: File): File? {
        if (!modelsDir.isDirectory) return null
        val candidates = modelsDir.listFiles()
            ?.filter { file ->
                file.isFile && (file.extension.equals("bbpack", ignoreCase = true) ||
                    file.extension.equals("qtts", ignoreCase = true))
            }
            ?.sortedBy { it.name }
            .orEmpty()
        return candidates.firstOrNull { validateFile(it) is PackValidationResult.Valid }
    }

    fun buildHeaderForTest(
        version: Int = QTTS_VERSION,
        flags: Int = 0,
        fingerprint: ByteArray = ByteArray(FINGERPRINT_LEN) { 0x42 }
    ): ByteArray {
        require(fingerprint.size == FINGERPRINT_LEN) {
            "Fingerprint must be $FINGERPRINT_LEN bytes"
        }
        val header = ByteArray(QTTS_HEADER_LEN)
        System.arraycopy(QTTS_MAGIC, 0, header, 0, QTTS_MAGIC.size)
        val buf = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(OFFSET_VERSION, version)
        buf.putInt(OFFSET_FLAGS, flags)
        System.arraycopy(fingerprint, 0, header, OFFSET_FINGERPRINT, FINGERPRINT_LEN)
        val crc = CRC32()
        crc.update(header, 0, OFFSET_CRC32)
        buf.putInt(OFFSET_CRC32, crc.value.toInt())
        return header
    }

    private const val HEX_CHARS = "0123456789abcdef"
}
