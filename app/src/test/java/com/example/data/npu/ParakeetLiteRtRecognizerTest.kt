package com.example.data.npu

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ParakeetLiteRtRecognizerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun slices5sWindowsWith2sOverlapAndMergesSeams() {
        val pcm10s = FloatArray(10 * ParakeetLiteRtRecognizer.SAMPLE_RATE_HZ) { 0.1f }
        val windows = ParakeetLiteRtRecognizer.sliceWindows(pcm10s)
        assertTrue(windows.size >= 3)
        assertEquals(ParakeetLiteRtRecognizer.WINDOW_SAMPLES_5S, windows.first().size)

        val merged = ParakeetLiteRtRecognizer.mergeOverlappingTranscripts(
            listOf(
                "testing offline parakeet dictation on",
                "parakeet dictation on pixel ten pro"
            )
        )
        assertEquals("testing offline parakeet dictation on pixel ten pro", merged)
        assertEquals("", ParakeetLiteRtRecognizer.mergeOverlappingTranscripts(listOf("", "   ")))
    }

    @Test
    fun sdk36SkipsPrecompiledEncoderAndFallsBackToPortableModel() {
        val modelDir = tempFolder.newFolder("models36")
        val aotDir = tempFolder.newFolder("aot36")
        val precompiled = File(modelDir, TensorSoc.GOOGLE_TENSOR_G5.precompiledEncoderFileName).apply { writeText("pre") }
        val portable = File(modelDir, ParakeetLiteRtRecognizer.PORTABLE_I8_FILE).apply { writeText("i8") }
        val attempts = mutableListOf<Pair<String, NpuExecutionPath>>()
        var closedCount = 0

        val recognizer = ParakeetLiteRtRecognizer(
            modelDir = modelDir,
            aotRootDir = aotDir,
            backendFactory = { file, path, _ ->
                attempts.add(file.name to path)
                if (path == NpuExecutionPath.ON_DEVICE_JIT_AOT_NPU) {
                    throw IllegalStateException("JIT plugin unavailable in test")
                }
                object : ParakeetWindowDecoder {
                    override fun decodeWindow(samples16k: FloatArray): String = "ok"
                    override fun close() { closedCount++ }
                }
            },
            socModelProvider = { "laguna" },
            sdkIntProvider = { 36 },
            hasCompilerPlugin = true,
            hasGpuOpenCl = true
        )

        assertEquals("ok", recognizer.transcribe(FloatArray(2000)))
        assertEquals(NpuExecutionPath.GPU_OPENCL, recognizer.activeExecutionPath)
        assertEquals(portable.canonicalPath, recognizer.selectedModelFile?.canonicalPath)
        assertTrue(attempts.none { it.first == precompiled.name })
        assertEquals(
            listOf(
                portable.name to NpuExecutionPath.ON_DEVICE_JIT_AOT_NPU,
                portable.name to NpuExecutionPath.GPU_OPENCL
            ),
            attempts
        )
        recognizer.close()
        recognizer.close()
        assertEquals(1, closedCount)
    }

    @Test
    fun sdk37SelectsPrecompiledTensorG5EncoderWhenPresent() {
        val modelDir = tempFolder.newFolder("models37")
        val aotDir = tempFolder.newFolder("aot37")
        val precompiled = File(modelDir, TensorSoc.GOOGLE_TENSOR_G5.precompiledEncoderFileName).apply { writeText("pre") }
        File(modelDir, ParakeetLiteRtRecognizer.PORTABLE_I8_FILE).apply { writeText("i8") }

        ParakeetLiteRtRecognizer(
            modelDir = modelDir,
            aotRootDir = aotDir,
            backendFactory = { _, _, _ ->
                object : ParakeetWindowDecoder {
                    override fun decodeWindow(samples16k: FloatArray): String = "fast"
                    override fun close() = Unit
                }
            },
            socModelProvider = { "laguna" },
            sdkIntProvider = { 37 },
            hasCompilerPlugin = true,
            hasGpuOpenCl = true
        ).use { rec ->
            assertEquals("fast", rec.transcribe(FloatArray(2000)))
            assertEquals(NpuExecutionPath.PRECOMPILED_NPU_AOT, rec.activeExecutionPath)
            assertEquals(precompiled.canonicalPath, rec.selectedModelFile?.canonicalPath)
        }
    }
}
