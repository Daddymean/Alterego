package com.example.data.npu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class TensorNpuPolicyTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun tensorG5OnSdk37UsesPrecompiledEncoder() {
        val decision = TensorNpuPolicy.resolveDispatch(
            socModel = "laguna",
            sdkInt = 37,
            hasCompilerPlugin = true,
            hasGpuOpenCl = true
        )
        assertEquals(TensorSoc.GOOGLE_TENSOR_G5, decision.detectedSoc)
        assertEquals(TensorSoc.GOOGLE_TENSOR_G5, decision.precompiledSoc)
        assertTrue(decision.usePrecompiledEncoder)
        assertEquals(
            listOf(
                NpuExecutionPath.PRECOMPILED_NPU_AOT,
                NpuExecutionPath.ON_DEVICE_JIT_AOT_NPU,
                NpuExecutionPath.GPU_OPENCL,
                NpuExecutionPath.CPU_XNNPACK
            ),
            decision.orderedFallbacks
        )
    }

    @Test
    fun tensorG5OnAndroid16Sdk36FallsBackCleanly() {
        val full = TensorNpuPolicy.resolveDispatch(
            socModel = "Google Tensor G5",
            sdkInt = 36,
            hasCompilerPlugin = true,
            hasGpuOpenCl = true
        )
        assertEquals(TensorSoc.GOOGLE_TENSOR_G5, full.detectedSoc)
        assertNull(full.precompiledSoc)
        assertFalse(full.usePrecompiledEncoder)
        assertEquals(
            listOf(
                NpuExecutionPath.ON_DEVICE_JIT_AOT_NPU,
                NpuExecutionPath.GPU_OPENCL,
                NpuExecutionPath.CPU_XNNPACK
            ),
            full.orderedFallbacks
        )
        assertTrue(full.reason.contains("36"))

        val cpuOnly = TensorNpuPolicy.resolveDispatch(
            socModel = "laguna",
            sdkInt = 36,
            hasCompilerPlugin = false,
            hasGpuOpenCl = false
        )
        assertEquals(listOf(NpuExecutionPath.CPU_XNNPACK), cpuOnly.orderedFallbacks)
    }

    @Test
    fun minSdk24And25FallBackToCpuXnnpack() {
        for (sdk in listOf(24, 25)) {
            val decision = TensorNpuPolicy.resolveDispatch(
                socModel = "laguna",
                sdkInt = sdk,
                hasCompilerPlugin = true,
                hasGpuOpenCl = true
            )
            assertNull(decision.detectedSoc)
            assertFalse(decision.usePrecompiledEncoder)
            assertEquals(listOf(NpuExecutionPath.CPU_XNNPACK), decision.orderedFallbacks)
        }
    }

    @Test
    fun stageGoogleTensorDispatchDirSymlinksOnlyGoogleTensorLibs() {
        val nativeDir = tempFolder.newFolder("nativeLibDir")
        val noBackup = tempFolder.newFolder("noBackup")
        File(nativeDir, TensorNpuPolicy.GOOGLE_TENSOR_DISPATCH_LIB).writeText("tensor-dispatch")
        File(nativeDir, TensorNpuPolicy.GOOGLE_TENSOR_COMPILER_PLUGIN_LIB).writeText("tensor-compiler")
        File(nativeDir, "libLiteRtDispatch_Qualcomm.so").writeText("qcom-dispatch")
        File(nativeDir, "libLiteRtDispatch_MediaTek.so").writeText("mtk-dispatch")

        val staged = TensorNpuPolicy.stageGoogleTensorDispatchDir(nativeDir, noBackup)
        assertNotNull(staged)
        val names = staged!!.listFiles()!!.map { it.name }.sorted()
        assertEquals(
            listOf(
                TensorNpuPolicy.GOOGLE_TENSOR_COMPILER_PLUGIN_LIB,
                TensorNpuPolicy.GOOGLE_TENSOR_DISPATCH_LIB
            ),
            names
        )
        for (name in names) {
            assertTrue(Files.isSymbolicLink(File(staged, name).toPath()))
        }
    }

    @Test
    fun liteRtRuntimeClassesArePresentOnRuntimeClasspath() {
        val avail = LiteRtRuntimeBridge.probeAvailability(sdkInt = 36)
        assertTrue("Expected LiteRT CompiledModel on runtime classpath", avail.liteRtPresent)
        assertTrue("Expected LiteRT-LM Engine on runtime classpath", avail.liteRtLmPresent)
        assertTrue("Expected API 36 to be supported", avail.apiSupported)
    }
}
