package com.example.data.grim

import java.security.SecureRandom
import java.util.Arrays
import java.util.Locale
import java.util.zip.CRC32

// Offline Physical Key Recovery Ceremony (Orphaned Vault Protection):
// Pure-Kotlin Shamir k-of-n secret sharing over GF(2^8) (irreducible polynomial 0x11B)
// with CRC32-verified printable paper/steel share codes:
//   GRIM1-<K>OF<N>-<IDX>-<HEX>-<CRC32_8HEX>

internal data class GrimRecoveryCeremony(
    val passphrase: CharArray,
    val shares: List<String>,
    val threshold: Int,
    val totalShares: Int,
)

internal object GrimShamirRecovery {
    private const val PREFIX = "GRIM1"
    private const val MIN_SHARES = 2
    private const val MAX_SHARES = 15
    private const val HEX = "0123456789ABCDEF"

    private fun gfAdd(a: Int, b: Int): Int = a xor b

    private fun gfMul(a: Int, b: Int): Int {
        var x = a and 0xFF
        var y = b and 0xFF
        var p = 0
        for (i in 0 until 8) {
            if ((y and 1) != 0) p = p xor x
            val hi = x and 0x80
            x = (x shl 1) and 0xFF
            if (hi != 0) x = x xor 0x1B
            y = y ushr 1
        }
        return p
    }

    private fun gfPow(base: Int, exp: Int): Int {
        var result = 1
        var b = base and 0xFF
        var e = exp
        while (e > 0) {
            if ((e and 1) != 0) result = gfMul(result, b)
            b = gfMul(b, b)
            e = e ushr 1
        }
        return result
    }

    private fun gfInv(a: Int): Int {
        require(a != 0) { "Division by zero in GF(2^8)" }
        return gfPow(a, 254)
    }

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private fun fromHex(hex: String): ByteArray {
        if (hex.isEmpty() || hex.length % 2 != 0) {
            throw GrimRecoveryException("Invalid recovery share hex encoding.")
        }
        return ByteArray(hex.length / 2) { i ->
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) throw GrimRecoveryException("Invalid recovery share character.")
            ((hi shl 4) or lo).toByte()
        }
    }

    private fun crc32Hex(body: String): String {
        val crc = CRC32()
        crc.update(body.toByteArray(Charsets.US_ASCII))
        return String.format(Locale.ROOT, "%08X", crc.value)
    }

    fun split(
        secret: ByteArray,
        threshold: Int,
        totalShares: Int,
        random: SecureRandom = SecureRandom(),
    ): List<String> {
        if (secret.isEmpty()) throw GrimRecoveryException("Cannot split an empty secret.")
        if (threshold !in MIN_SHARES..MAX_SHARES || totalShares !in threshold..MAX_SHARES) {
            throw GrimRecoveryException("Invalid Shamir parameters ($threshold-of-$totalShares).")
        }
        val shareBytes = Array(totalShares) { ByteArray(secret.size) }
        val coeffs = IntArray(threshold)
        for (byteIdx in secret.indices) {
            coeffs[0] = secret[byteIdx].toInt() and 0xFF
            for (c in 1 until threshold) {
                coeffs[c] = random.nextInt(256)
            }
            for (x in 1..totalShares) {
                var y = 0
                var xPow = 1
                for (c in 0 until threshold) {
                    y = gfAdd(y, gfMul(coeffs[c], xPow))
                    xPow = gfMul(xPow, x)
                }
                shareBytes[x - 1][byteIdx] = y.toByte()
            }
        }
        Arrays.fill(coeffs, 0)
        return shareBytes.mapIndexed { idx, bytes ->
            val body = "$PREFIX-${threshold}OF${totalShares}-${idx + 1}-${toHex(bytes)}"
            "$body-${crc32Hex(body)}"
        }
    }

    private data class ParsedShare(val threshold: Int, val total: Int, val index: Int, val data: ByteArray)

    private fun parseShare(raw: String): ParsedShare {
        val clean = raw.trim().uppercase(Locale.ROOT)
        val parts = clean.split('-')
        if (parts.size != 5 || parts[0] != PREFIX) {
            throw GrimRecoveryException("Malformed recovery share format.")
        }
        val body = parts.subList(0, 4).joinToString("-")
        if (parts[4] != crc32Hex(body)) {
            throw GrimRecoveryException("Recovery share checksum mismatch (corrupted share).")
        }
        val kn = parts[1].split("OF")
        if (kn.size != 2) throw GrimRecoveryException("Invalid share threshold header.")
        val k = kn[0].toIntOrNull() ?: throw GrimRecoveryException("Invalid share threshold.")
        val n = kn[1].toIntOrNull() ?: throw GrimRecoveryException("Invalid share count.")
        val idx = parts[2].toIntOrNull() ?: throw GrimRecoveryException("Invalid share index.")
        if (k !in MIN_SHARES..MAX_SHARES || n !in k..MAX_SHARES || idx !in 1..n) {
            throw GrimRecoveryException("Share index or threshold out of range.")
        }
        return ParsedShare(k, n, idx, fromHex(parts[3]))
    }

    fun combine(shares: Collection<String>): ByteArray {
        if (shares.isEmpty()) throw GrimRecoveryException("No recovery shares provided.")
        val parsed = shares.map(::parseShare)
        val ref = parsed.first()
        if (parsed.any { it.threshold != ref.threshold || it.total != ref.total || it.data.size != ref.data.size }) {
            throw GrimRecoveryException("Recovery shares belong to incompatible ceremonies.")
        }
        if (parsed.size < ref.threshold) {
            throw GrimRecoveryException("Need at least ${ref.threshold} recovery shares (received ${parsed.size}).")
        }
        val unique = parsed.distinctBy { it.index }
        if (unique.size != parsed.size) {
            throw GrimRecoveryException("Duplicate recovery share index detected.")
        }
        val chosen = unique.take(ref.threshold)
        val out = ByteArray(ref.data.size)
        for (byteIdx in out.indices) {
            var secretByte = 0
            for (i in chosen.indices) {
                val xi = chosen[i].index
                val yi = chosen[i].data[byteIdx].toInt() and 0xFF
                var num = 1
                var den = 1
                for (j in chosen.indices) {
                    if (i == j) continue
                    val xj = chosen[j].index
                    num = gfMul(num, xj)
                    den = gfMul(den, xi xor xj)
                }
                val basis = gfMul(num, gfInv(den))
                secretByte = gfAdd(secretByte, gfMul(yi, basis))
            }
            out[byteIdx] = secretByte.toByte()
        }
        return out
    }

    fun createCeremony(
        threshold: Int = 2,
        totalShares: Int = 3,
        random: SecureRandom = SecureRandom(),
    ): GrimRecoveryCeremony {
        val raw = ByteArray(16).also(random::nextBytes)
        val passphraseHex = toHex(raw)
        val shares = try {
            split(passphraseHex.toByteArray(Charsets.US_ASCII), threshold, totalShares, random)
        } finally {
            Arrays.fill(raw, 0)
        }
        return GrimRecoveryCeremony(
            passphrase = passphraseHex.toCharArray(),
            shares = shares,
            threshold = threshold,
            totalShares = totalShares,
        )
    }

    fun recoverPassphrase(shares: Collection<String>): CharArray {
        val bytes = combine(shares)
        return try {
            String(bytes, Charsets.US_ASCII).toCharArray()
        } finally {
            Arrays.fill(bytes, 0)
        }
    }
}
