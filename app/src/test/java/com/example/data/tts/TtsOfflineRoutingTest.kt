package com.example.data.tts

import com.example.data.model.CompanionVoiceHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TtsOfflineRoutingTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun validatorAcceptsValidQttsHeaderAndRejectsCorruption() {
        val fp = ByteArray(16) { idx -> (idx + 1).toByte() }
        val valid = BellbirdPackValidator.buildHeaderForTest(
            version = BellbirdPackValidator.QTTS_VERSION,
            flags = 7,
            fingerprint = fp
        )
        val ok = BellbirdPackValidator.validateBytes(valid, valid.size.toLong())
        assertTrue(ok is PackValidationResult.Valid)
        val header = (ok as PackValidationResult.Valid).header
        assertEquals(1, header.version)
        assertEquals(7, header.flags)
        assertEquals("0102030405060708090a0b0c0d0e0f10", header.fingerprintHex)

        val badMagic = valid.copyOf()
        badMagic[0] = 'X'.code.toByte()
        assertTrue(BellbirdPackValidator.validateBytes(badMagic, badMagic.size.toLong()) is PackValidationResult.Invalid)

        val badVersion = BellbirdPackValidator.buildHeaderForTest(version = 2)
        assertTrue(BellbirdPackValidator.validateBytes(badVersion, badVersion.size.toLong()) is PackValidationResult.Invalid)

        val badCrc = valid.copyOf()
        badCrc[20] = (badCrc[20].toInt() xor 0x01).toByte()
        assertTrue(BellbirdPackValidator.validateBytes(badCrc, badCrc.size.toLong()) is PackValidationResult.Invalid)

        assertTrue(BellbirdPackValidator.validateBytes(valid.copyOf(64), 64L) is PackValidationResult.Invalid)
        assertTrue(BellbirdPackValidator.validateFile(File(tempFolder.root, "missing.bbpack")) is PackValidationResult.Invalid)
    }

    @Test
    fun findStagedPackSelectsValidPackAndSkipsCorruptFiles() {
        val dir = tempFolder.newFolder("bellbird_models")
        val corrupt = File(dir, "00_corrupt.bbpack")
        corrupt.writeBytes(ByteArray(128) { 0x11 })

        val valid = File(dir, "01_ming.qtts")
        valid.writeBytes(BellbirdPackValidator.buildHeaderForTest())

        val found = BellbirdPackValidator.findStagedPack(dir)
        assertNotNull(found)
        assertEquals("01_ming.qtts", found?.name)

        val emptyDir = tempFolder.newFolder("empty_models")
        assertNull(BellbirdPackValidator.findStagedPack(emptyDir))
    }

    @Test
    fun routingPolicyKeepsOfflineDefaultAndBlocksAutoCloudGemini() {
        val blankUnstaged = TtsRoutingPolicy.resolve(
            requestedVoiceKey = "",
            allowCloudGeminiTts = false,
            bellbirdPackReady = false
        )
        assertEquals(TtsRouteTarget.SYSTEM_LOCAL_TTS, blankUnstaged.target)
        assertEquals("", blankUnstaged.effectiveVoiceKey)

        val blankStaged = TtsRoutingPolicy.resolve(
            requestedVoiceKey = "",
            allowCloudGeminiTts = false,
            bellbirdPackReady = true
        )
        assertEquals(TtsRouteTarget.BELLBIRD_MING_NPU, blankStaged.target)
        assertEquals(CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY, blankStaged.effectiveVoiceKey)

        val bellbirdStaged = TtsRoutingPolicy.resolve(
            requestedVoiceKey = CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY,
            allowCloudGeminiTts = false,
            bellbirdPackReady = true
        )
        assertEquals(TtsRouteTarget.BELLBIRD_MING_NPU, bellbirdStaged.target)

        val bellbirdUnstaged = TtsRoutingPolicy.resolve(
            requestedVoiceKey = CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY,
            allowCloudGeminiTts = false,
            bellbirdPackReady = false
        )
        assertEquals(TtsRouteTarget.SYSTEM_LOCAL_TTS, bellbirdUnstaged.target)
        assertEquals("", bellbirdUnstaged.effectiveVoiceKey)

        val geminiNoOptInUnstaged = TtsRoutingPolicy.resolve(
            requestedVoiceKey = "gemini:Algenib",
            allowCloudGeminiTts = false,
            bellbirdPackReady = false
        )
        assertEquals(TtsRouteTarget.SYSTEM_LOCAL_TTS, geminiNoOptInUnstaged.target)

        val geminiNoOptInStaged = TtsRoutingPolicy.resolve(
            requestedVoiceKey = "gemini:Algenib",
            allowCloudGeminiTts = false,
            bellbirdPackReady = true
        )
        assertEquals(TtsRouteTarget.BELLBIRD_MING_NPU, geminiNoOptInStaged.target)
        assertEquals(CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY, geminiNoOptInStaged.effectiveVoiceKey)

        val geminiOptIn = TtsRoutingPolicy.resolve(
            requestedVoiceKey = "gemini:Kore",
            allowCloudGeminiTts = true,
            bellbirdPackReady = true
        )
        assertEquals(TtsRouteTarget.CLOUD_GEMINI_OPT_IN, geminiOptIn.target)
        assertEquals("gemini:Kore", geminiOptIn.effectiveVoiceKey)

        val explicitSystem = TtsRoutingPolicy.resolve(
            requestedVoiceKey = "en-us-x-sfg-local",
            allowCloudGeminiTts = false,
            bellbirdPackReady = true
        )
        assertEquals(TtsRouteTarget.SYSTEM_LOCAL_TTS, explicitSystem.target)
        assertEquals("en-us-x-sfg-local", explicitSystem.effectiveVoiceKey)
    }

    @Test
    fun companionVoiceHelperHandlesBellbirdAndPreservesExistingLabels() {
        assertTrue(CompanionVoiceHelper.DEFAULT_OFFLINE_VOICE_KEY.startsWith("bellbird:"))
        assertTrue(CompanionVoiceHelper.isBellbirdVoice("bellbird:ming-3.0-default"))
        assertFalse(CompanionVoiceHelper.isBellbirdVoice("gemini:Kore"))
        assertFalse(CompanionVoiceHelper.isBellbirdVoice(""))
        assertEquals("ming-3.0-default", CompanionVoiceHelper.extractBellbirdVoiceId("bellbird:"))
        assertEquals("ming-custom", CompanionVoiceHelper.extractBellbirdVoiceId("bellbird:ming-custom"))
        assertEquals(
            "Bellbird Ming 3.0 • ming-3.0-default",
            CompanionVoiceHelper.displayVoiceLabel("bellbird:ming-3.0-default")
        )
        assertEquals("System Default TTS", CompanionVoiceHelper.displayVoiceLabel(""))
        assertEquals("Gemini • Kore (Firm)", CompanionVoiceHelper.displayVoiceLabel("gemini:Kore"))
    }

    @Test
    fun engineDetectsStagedPackAndNativeBridgeFailsSafelyOnJvm() {
        val models = tempFolder.newFolder("models")
        val cache = tempFolder.newFolder("cache")
        val engine = BellbirdMingTtsEngine(models, cache)
        assertFalse(engine.hasValidStagedPack())

        File(models, "ming3.bbpack").writeBytes(ByteArray(64) { 0 })
        assertFalse(engine.hasValidStagedPack())

        File(models, "ming3.bbpack").writeBytes(BellbirdPackValidator.buildHeaderForTest())
        assertTrue(engine.hasValidStagedPack())

        assertFalse(BellbirdNativeBridge.isLibraryLoaded)
        assertFalse(engine.isPackReady())
    }
}
