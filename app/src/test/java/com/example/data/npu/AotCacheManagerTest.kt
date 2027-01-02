package com.example.data.npu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AotCacheManagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun compileCommitAndStaleInvalidationAcrossSdkUpgrade() {
        val root = tempFolder.newFolder("aot")
        val model = tempFolder.newFile("parakeet.tflite").apply { writeBytes(ByteArray(32) { 7 }) }
        val target = AotCacheManager.targetDir(root, "parakeet_tdt_0_6b_v3")
        val fp = AotCacheManager.sourceFingerprint(model)

        assertEquals(AotCompileState.NOT_COMPILED, AotCacheManager.inspect(target, fp, 36).state)

        val artifactDir = AotCacheManager.beginCompile(target)
        assertTrue(File(target, AotCacheManager.LOCK_FILE).isFile)
        File(artifactDir, "cache.bin").writeBytes(ByteArray(64) { 1 })

        val committed = AotCacheManager.commitCompile(
            targetDir = target,
            expectedFingerprint = fp,
            currentSdkInt = 36,
            artifactKind = AotArtifactKind.LITERT_NPU_AOT,
            backendLabel = "Tensor G5 JIT AoT",
            compileDurationMs = 1234L
        )
        assertEquals(AotCompileState.COMPILED, committed.state)
        assertFalse(File(target, AotCacheManager.LOCK_FILE).exists())

        val valid = AotCacheManager.inspect(target, fp, 36)
        assertEquals(AotCompileState.COMPILED, valid.state)
        assertEquals(64L, valid.cacheBytes)

        // OS upgrade Android 16 (36) -> Android 17 (37) must invalidate the cached AoT artifact.
        assertEquals(AotCompileState.STALE, AotCacheManager.inspect(target, fp, 37).state)
        // Changed source fingerprint must also mark cache STALE.
        assertEquals(AotCompileState.STALE, AotCacheManager.inspect(target, "other:0:0", 36).state)
    }

    @Test
    fun interruptedLockRecoversAndPurgesPartialArtifacts() {
        val root = tempFolder.newFolder("aot_lock")
        val target = AotCacheManager.targetDir(root, "model_key")
        val artifactDir = AotCacheManager.beginCompile(target)
        File(artifactDir, "partial.bin").writeBytes(ByteArray(16))

        val info = AotCacheManager.inspect(target, "fp", 36)
        assertEquals(AotCompileState.FAILED, info.state)
        assertFalse(File(target, AotCacheManager.LOCK_FILE).exists())
        assertEquals(0L, info.cacheBytes)
        assertFalse(File(artifactDir, "partial.bin").exists())
    }

    @Test
    fun targetDirSanitizesTraversalSegments() {
        val root = tempFolder.newFolder("aot_safe")
        val target = AotCacheManager.targetDir(root, "../escape/../../bad")
        val rootPath = root.canonicalFile.path
        val targetPath = target.canonicalFile.path
        assertTrue(targetPath == rootPath || targetPath.startsWith(rootPath + File.separator))
    }
}
