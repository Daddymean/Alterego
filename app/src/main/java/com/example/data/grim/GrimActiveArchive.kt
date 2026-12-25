package com.example.data.grim

import android.os.Build
import androidx.annotation.RequiresApi
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

// Recovery bytes move only through a destination the caller already opened.
// Nothing in this path selects a cloud provider or opens a network connection.

internal interface GrimSelectedDestination {
    fun openOutput(): OutputStream
    fun openInput(): InputStream
}

internal fun grimRejectRemoteArchiveDestination(scheme: String?) {
    if (!scheme.equals("content", ignoreCase = true)) {
        throw GrimActiveStorageException(
            "Recovery archives are written only to a content destination you choose."
        )
    }
}

@RequiresApi(Build.VERSION_CODES.O)
internal object GrimUserArchive {
    fun export(
        vault: GrimActiveVault,
        secret: CharArray,
        destination: GrimSelectedDestination,
        iterations: Int = GRIM_RECOVERY_DEFAULT_ITERATIONS
    ): GrimArchiveSummary {
        val (bytes, summary) = grimExportRecoveryArchive(vault.records(), secret, iterations)
        destination.openOutput().use { it.write(bytes) }
        return summary
    }

    fun restore(
        destination: GrimSelectedDestination,
        secret: CharArray,
        vault: GrimActiveVault
    ): GrimArchiveSummary {
        val bytes = destination.openInput().use { input ->
            val read = input.readAtMost(MAX_ARCHIVE_BYTES + 1)
            if (read.size > MAX_ARCHIVE_BYTES) {
                throw GrimRecoveryException("Archive size is not plausible.")
            }
            read
        }
        return grimRestoreRecoveryArchive(bytes, secret, vault)
    }

    fun exportFullStackShamir(
        vault: GrimRecoveryStore,
        destination: GrimSelectedDestination,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        catalogState: GrimFieldCatalogState = GrimFieldSourcing.exportCatalogSnapshot(),
        threshold: Int = 2,
        totalShares: Int = 3,
        iterations: Int = GRIM_RECOVERY_DEFAULT_ITERATIONS,
    ): GrimFullStackBundle {
        val bundle = GrimFullStackRecovery.exportWithShamir(
            vault = vault,
            soul = soul,
            catalogState = catalogState,
            threshold = threshold,
            totalShares = totalShares,
            iterations = iterations,
        )
        destination.openOutput().use { it.write(bundle.archiveBytes) }
        return bundle
    }

    fun restoreFullStackShamir(
        destination: GrimSelectedDestination,
        shares: Collection<String>,
        vault: GrimRecoveryStore,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        currentCatalog: () -> GrimFieldCatalogState = GrimFieldSourcing::exportCatalogSnapshot,
        installCatalogIfEmpty: (GrimFieldCatalogState) -> Boolean = GrimFieldSourcing::restoreCatalogIfEmpty,
    ): GrimArchiveSummary {
        val bytes = destination.openInput().use { input ->
            val read = input.readAtMost(MAX_ARCHIVE_BYTES + 1)
            if (read.size > MAX_ARCHIVE_BYTES) {
                throw GrimRecoveryException("Archive size is not plausible.")
            }
            read
        }
        return GrimFullStackRecovery.restoreWithShamir(
            archiveBytes = bytes,
            shares = shares,
            targetVault = vault,
            targetSoul = soul,
            currentCatalog = currentCatalog,
            installCatalogIfEmpty = installCatalogIfEmpty,
        )
    }

    fun exportSoulDeltaToDestination(
        destination: GrimSelectedDestination,
        sinceSeq: Long,
        secret: CharArray,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        iterations: Int = GRIM_SYNC_DEFAULT_ITERATIONS,
    ): GrimSoulDeltaSummary {
        val (bytes, summary) = exportSoulDelta(soul, sinceSeq, secret, iterations)
        destination.openOutput().use { it.write(bytes) }
        return summary
    }

    fun importSoulDeltaFromDestination(
        destination: GrimSelectedDestination,
        secret: CharArray,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
    ): Int {
        val bytes = destination.openInput().use { input ->
            val read = input.readAtMost(MAX_ARCHIVE_BYTES + 1)
            if (read.size > MAX_ARCHIVE_BYTES) {
                throw GrimRecoveryException("Sync delta size is not plausible.")
            }
            read
        }
        return importSoulDelta(bytes, secret, soul)
    }
}

private const val MAX_ARCHIVE_BYTES = 4 * 1024 * 1024

private fun InputStream.readAtMost(limit: Int): ByteArray {
    val buffer = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    var remaining = limit
    while (remaining > 0) {
        val count = read(chunk, 0, minOf(chunk.size, remaining))
        if (count < 0) break
        buffer.write(chunk, 0, count)
        remaining -= count
    }
    return buffer.toByteArray()
}

@RequiresApi(Build.VERSION_CODES.O)
internal class GrimActiveStores(
    val history: GrimHistory,
    val memory: GrimMemory,
    val vault: GrimActiveVault,
    val networkAudit: GrimNetworkAuditLog = GrimNetworkAuditLog()
) {
    fun exportTo(
        destination: GrimSelectedDestination,
        secret: CharArray,
        iterations: Int = GRIM_RECOVERY_DEFAULT_ITERATIONS
    ): GrimArchiveSummary = GrimUserArchive.export(vault, secret, destination, iterations)

    fun restoreFrom(
        destination: GrimSelectedDestination,
        secret: CharArray
    ): GrimArchiveSummary = GrimUserArchive.restore(destination, secret, vault)

    fun exportFullStackShamirTo(
        destination: GrimSelectedDestination,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        catalogState: GrimFieldCatalogState = GrimFieldSourcing.exportCatalogSnapshot(),
        threshold: Int = 2,
        totalShares: Int = 3,
        iterations: Int = GRIM_RECOVERY_DEFAULT_ITERATIONS,
    ): GrimFullStackBundle = GrimUserArchive.exportFullStackShamir(
        vault = vault,
        destination = destination,
        soul = soul,
        catalogState = catalogState,
        threshold = threshold,
        totalShares = totalShares,
        iterations = iterations,
    )

    fun restoreFullStackShamirFrom(
        destination: GrimSelectedDestination,
        shares: Collection<String>,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        currentCatalog: () -> GrimFieldCatalogState = GrimFieldSourcing::exportCatalogSnapshot,
        installCatalogIfEmpty: (GrimFieldCatalogState) -> Boolean = GrimFieldSourcing::restoreCatalogIfEmpty,
    ): GrimArchiveSummary = GrimUserArchive.restoreFullStackShamir(
        destination = destination,
        shares = shares,
        vault = vault,
        soul = soul,
        currentCatalog = currentCatalog,
        installCatalogIfEmpty = installCatalogIfEmpty,
    )

    fun exportSoulDeltaTo(
        destination: GrimSelectedDestination,
        sinceSeq: Long,
        secret: CharArray,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
        iterations: Int = GRIM_SYNC_DEFAULT_ITERATIONS,
    ): GrimSoulDeltaSummary = GrimUserArchive.exportSoulDeltaToDestination(
        destination = destination,
        sinceSeq = sinceSeq,
        secret = secret,
        soul = soul,
        iterations = iterations,
    )

    fun importSoulDeltaFrom(
        destination: GrimSelectedDestination,
        secret: CharArray,
        soul: GrimSovereignSoul = GrimSovereignSoul.session,
    ): Int = GrimUserArchive.importSoulDeltaFromDestination(
        destination = destination,
        secret = secret,
        soul = soul,
    )
}
