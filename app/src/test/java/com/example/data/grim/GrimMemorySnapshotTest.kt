package com.example.data.grim

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GrimMemorySnapshotTest {
    private val stored = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences("grim_snapshot_test", Context.MODE_PRIVATE)

    private class CountingPreferences(private val delegate: SharedPreferences) :
        SharedPreferences by delegate {
        var snapshots = 0
            private set
        var booleanReads = 0
            private set

        override fun getAll(): Map<String, *> {
            snapshots++
            return delegate.all
        }

        override fun getBoolean(key: String?, defValue: Boolean): Boolean {
            booleanReads++
            return delegate.getBoolean(key, defValue)
        }
    }

    @Test fun enabledRecallReadsExactlyOneSnapshotAndPreservesTopicOrderAndCap() = runTest {
        assertTrue(stored.edit().clear()
            .putString("always", "synthetic preference")
            .putString("auction", "synthetic fees")
            .putString("books", "synthetic editions")
            .putString("coins", "synthetic grades")
            .commit())
        val counted = CountingPreferences(stored)
        val result = GrimMemory(counted).recall("AUCTION auction books coins")
        assertEquals(listOf("always", "auction", "books"), result.topics)
        assertTrue(result.json.contains("synthetic fees"))
        assertFalse(result.json.contains("synthetic grades"))
        assertEquals(1, counted.snapshots)
        assertEquals(0, counted.booleanReads)
    }

    @Test fun eachRecallReadsFreshStateAndPauseSuppressesEvenAlways() = runTest {
        assertTrue(stored.edit().clear().putString("always", "first").commit())
        val counted = CountingPreferences(stored)
        val memory = GrimMemory(counted)
        assertTrue(memory.recall("hello").json.contains("first"))
        memory.execute("/memory off")
        assertEquals(GrimRecall(), memory.recall("hello"))
        assertTrue(stored.edit().putString("always", "second").commit())
        memory.execute("/memory on")
        val resumed = memory.recall("hello")
        assertTrue(resumed.json.contains("second"))
        assertFalse(resumed.json.contains("first"))
        assertEquals(3, counted.snapshots)
        assertEquals(0, counted.booleanReads)
    }

    @Test fun listingUsesOneSnapshotEvenWhenRecallIsPaused() = runTest {
        assertTrue(stored.edit().clear()
            .putBoolean(":paused", true)
            .putString("auction", "synthetic note")
            .commit())
        val counted = CountingPreferences(stored)
        val listing = GrimMemory(counted).execute("/memory").message
        assertTrue(listing.startsWith("Recall paused"))
        assertTrue(listing.contains("auction = synthetic note"))
        assertFalse(listing.contains(":paused"))
        assertEquals(1, counted.snapshots)
        assertEquals(0, counted.booleanReads)
    }

    @Test fun malformedPauseFlagDoesNotSilentlyEnableRecallOrListing() = runTest {
        assertTrue(stored.edit().clear()
            .putString(":paused", "false")
            .putString("always", "synthetic private note")
            .commit())
        val counted = CountingPreferences(stored)
        val memory = GrimMemory(counted)
        assertTrue(runCatching { memory.recall("hello") }.exceptionOrNull() is ClassCastException)
        assertTrue(runCatching { memory.execute("/memory") }.exceptionOrNull() is ClassCastException)
        assertEquals(2, counted.snapshots)
        assertEquals(0, counted.booleanReads)
    }

    @Test fun emptyStoreReadsOnceWithoutAttachingNotes() = runTest {
        assertTrue(stored.edit().clear().commit())
        val counted = CountingPreferences(stored)
        assertEquals(GrimRecall(), GrimMemory(counted).recall("nothing saved"))
        assertEquals(1, counted.snapshots)
        assertEquals(0, counted.booleanReads)
    }
}
