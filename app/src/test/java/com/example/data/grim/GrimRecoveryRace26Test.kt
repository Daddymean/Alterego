package com.example.data.grim

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

// PRIV-02: concurrent restore into one synthetic store. No real memories.
// The slow KDF is the window a real writer can land in; installIfEmpty must
// keep that write and fail the restore with a typed error.
class GrimRecoveryRace26Test {
    private val secret = "synthetic-recovery-secret".toCharArray()
    private val archived = listOf(GrimRecoveryRecord("note", "old", "from archive"))
    private val concurrent = listOf(GrimRecoveryRecord("note", "new", "written during restore"))

    @Test fun R1_concurrentWriteDuringRestoreSurvives() {
        val (archive, _) = grimExportRecoveryArchive(archived, secret, 2_000_000)
        val store = GrimInMemoryRecoveryStore()
        val started = CountDownLatch(1)
        var restoreError: Throwable? = null
        val restorer = thread {
            started.countDown()
            try {
                grimRestoreRecoveryArchive(archive, secret, store)
            } catch (t: Throwable) {
                restoreError = t
            }
        }
        started.await()
        Thread.sleep(150) // restore is inside PBKDF2 (2_000_000 iterations)
        assertTrue(store.installIfEmpty(concurrent))
        restorer.join()
        assertEquals(concurrent, store.records())
        assertTrue(restoreError is GrimRecoveryException)
    }

    // N parallel restores of the same archive into one store: exactly one wins.
    @Test fun R2_parallelRestoresExactlyOneWins() {
        val (archive, _) = grimExportRecoveryArchive(archived, secret, 100_000)
        val store = GrimInMemoryRecoveryStore()
        val ok = AtomicInteger()
        val typedFail = AtomicInteger()
        val other = AtomicInteger()
        val pool = Executors.newFixedThreadPool(8)
        val gate = CountDownLatch(1)
        val tasks = (1..16).map {
            pool.submit {
                gate.await()
                try {
                    grimRestoreRecoveryArchive(archive, secret, store)
                    ok.incrementAndGet()
                } catch (e: GrimRecoveryException) {
                    typedFail.incrementAndGet()
                } catch (e: Throwable) {
                    other.incrementAndGet()
                }
            }
        }
        gate.countDown()
        tasks.forEach { it.get() }
        pool.shutdown()
        assertEquals(1, ok.get())
        assertEquals(15, typedFail.get())
        assertEquals(0, other.get())
        assertEquals(archived, store.records())
    }

    @Test fun R3_recordsSnapshotCannotMutateStore() {
        val store = GrimInMemoryRecoveryStore()
        assertTrue(store.installIfEmpty(archived + GrimRecoveryRecord("note", "second", "synthetic")))
        val before = store.records().toList()
        try {
            (store.records() as MutableList<GrimRecoveryRecord>).add(concurrent[0])
        } catch (e: Exception) {
            // A snapshot that refuses the cast is also safe.
        }
        assertEquals(before, store.records())
    }
}
