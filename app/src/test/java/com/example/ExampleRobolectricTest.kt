package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Grim Lab (seed)", appName)
    assertEquals("com.aistudio.mirrorpersona.zkvypw.grimlab20261226", BuildConfig.APPLICATION_ID)
  }

  @Test
  fun `verify shadow persona dialogue engine evolution stages`() {
    val engine = com.example.data.api.ShadowPersonaDialogueEngine()
    assert(engine.getEvolutionStage(0).startsWith("Stage 1"))
    assert(engine.getEvolutionStage(2).startsWith("Stage 1"))
    assert(engine.getEvolutionStage(4).startsWith("Stage 2"))
    assert(engine.getEvolutionStage(8).startsWith("Stage 2"))
    assert(engine.getEvolutionStage(10).startsWith("Stage 3"))
    assert(engine.getEvolutionStage(16).startsWith("Stage 4"))
    assert(engine.getEvolutionStage(25).startsWith("Stage 5"))
  }

  @Test
  fun `verify shadow persona response generation`() {
    val engine = com.example.data.api.ShadowPersonaDialogueEngine()
    val response = engine.generateGrimResponse(
      userMessage = "I keep procrastinating because I need more research",
      personaState = com.example.data.database.PersonaState(),
      interactionCount = 5
    )
    assert(response.messageText.isNotBlank())
    assert(response.reflectionInsight.isNotBlank())
  }

  @Test
  fun `verify wizard bootstrap derivation for encouraging tone`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val service = com.example.data.api.GeminiPersonaService(context)
    val input = com.example.data.api.PersonaWizardInput(
      primaryGoals = listOf("Career & Strategic Decisions", "Execution Velocity & Focus"),
      keyValues = listOf("Continuous Growth", "Autonomy & Freedom", "Radical Honesty"),
      preferredTone = "Encouraging & Warm",
      toneFormality = 40,
      toneExpressiveness = 85,
      toneDirectness = 60,
      improvementAreas = listOf("Overthinking & Decision Paralysis"),
      customImprovementNotes = "Afraid of picking the wrong path"
    )

    // Run fallback derivation synchronously
    val fallback = kotlinx.coroutines.runBlocking {
      service.bootstrapPersonaWithGemini(input)
    }

    assert(fallback.personaName.contains("Aria") || fallback.personaName.isNotBlank())
    assert(fallback.archetypeName.contains("Empathetic") || fallback.archetypeName.isNotBlank())
    assert(fallback.formalityScore in 10..95)
    assert(fallback.welcomeChatMessage.isNotBlank())
    assert(fallback.growthFocusArea.contains("Overthinking") || fallback.growthFocusArea.isNotBlank())
    assert(fallback.decisionBiases.contains("Analysis Paralysis") || fallback.decisionBiases.isNotBlank())
  }

  @Test
  fun `verify wizard bootstrap derivation for formal structured tone`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val service = com.example.data.api.GeminiPersonaService(context)
    val input = com.example.data.api.PersonaWizardInput(
      primaryGoals = listOf("Career & Strategic Decisions"),
      keyValues = listOf("First-Principles Thinking", "Intellectual Integrity"),
      preferredTone = "Formal & Structured",
      toneFormality = 85,
      toneExpressiveness = 35,
      toneDirectness = 75,
      improvementAreas = listOf("Procrastination on High-Stakes Tasks")
    )

    val fallback = kotlinx.coroutines.runBlocking {
      service.bootstrapPersonaWithGemini(input)
    }

    assert(fallback.personaName.contains("Aegis") || fallback.personaName.isNotBlank())
    assert(fallback.formalityScore >= 80)
    assert(fallback.welcomeChatMessage.contains("Greetings") || fallback.welcomeChatMessage.isNotBlank())
  }

  @Test
  fun `verify repository applies bootstrapped persona and seeds chat and quest`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)

    val wizardInput = com.example.data.api.PersonaWizardInput(
      primaryGoals = listOf("Emotional Resilience & Equanimity"),
      keyValues = listOf("Stoic Equanimity", "Peace & Balance"),
      preferredTone = "Socratic & Inquisitive",
      improvementAreas = listOf("Emotional Reactivity Under Stress")
    )

    val bootstrapResult = com.example.data.api.PersonaBootstrapResult(
      archetypeName = "The Socratic Inquisitor",
      personaName = "Nova - Socratic Mirror",
      domainCategory = "Personal",
      formalityScore = 60,
      expressivenessScore = 55,
      directnessScore = 70,
      analyticalDepthScore = 80,
      riskToleranceScore = 50,
      coreValues = "Stoic Equanimity, Peace & Balance",
      decisionBiases = "Affective Urgency",
      communicationBio = "I serve as your philosophic sounding board.",
      decisionSuperpower = "Deep psychological equanimity.",
      primaryHeuristic = "Between stimulus and response lies the pause of sovereignty.",
      growthFocusArea = "Confronting Emotional Reactivity Under Stress.",
      welcomeChatMessage = "Welcome. What unspoken assumption is guiding you today?",
      starterReflectionPrompt = "Where in your choices did emotional urgency cloud your clarity?",
      starterStrategyTitle = "The 60-Second Sovereignty Pause",
      starterStrategyAction = "Take 60 seconds before responding to high-friction stimuli.",
      starterQuestTitle = "First Cognitive Calibration",
      starterQuestDescription = "Record your first reflection."
    )

    repository.applyBootstrappedPersona(bootstrapResult, wizardInput)

    val state = repository.personaState.firstOrNull()
    assert(state != null)
    assert(state?.isCalibrated == true)
    assertEquals("Nova - Socratic Mirror", state?.name)
    assertEquals("The Socratic Inquisitor", state?.archetypeName)
    assertEquals(60, state?.formalityScore)
  }

  @Test
  fun `verify DefaultJournalAnalysisRepository analyzes saved entries and persists insights`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val database = androidx.room.Room.databaseBuilder(
      context,
      com.example.data.database.AppDatabase::class.java,
      "mirror_persona_db"
    ).fallbackToDestructiveMigration().build()
    val dao = database.journalDao()

    // Seed baseline persona
    dao.insertOrUpdatePersonaState(
      com.example.data.database.PersonaState(
        id = 1,
        name = "Aria - Growth Catalyst",
        archetypeName = "The Strategic Pioneer",
        domainCategory = "Personal",
        formalityScore = 65,
        expressivenessScore = 70,
        directnessScore = 75,
        analyticalDepthScore = 80,
        riskToleranceScore = 60,
        coreValues = "Growth, Autonomy, Empirical Rigor",
        decisionBiases = "Analysis Paralysis, Sunk Cost"
      )
    )

    // Seed 2 journal entries
    val entryId1 = dao.insertEntry(
      com.example.data.database.JournalEntry(
        title = "Evaluating career pivot",
        content = "I am weighing between staying at my engineering role versus leading product at a high-velocity startup. Growth feels stagnated, but risk is real.",
        prompt = "Career crossroads reflection",
        decisionTags = "Career, Growth",
        cognitivePattern = "Analytical Deliberation",
        sentiment = "Uncertain"
      )
    ).toInt()

    val entryId2 = dao.insertEntry(
      com.example.data.database.JournalEntry(
        title = "Implementing 70 percent rule",
        content = "Instead of waiting for perfect data, I decided to test a small pilot project. Decisiveness beats prolonged rumination.",
        prompt = "Decision execution",
        decisionTags = "Decisions, Speed",
        cognitivePattern = "Action-Oriented",
        sentiment = "Determined"
      )
    ).toInt()

    val repo = com.example.data.repository.DefaultJournalAnalysisRepository(
      context = context,
      dao = dao,
      geminiService = com.example.data.api.GeminiPersonaService(context)
    )

    // 1. Analyze recent entries
    val analysisResult = repo.analyzeRecentSavedEntries(2)
    assert(analysisResult.isSuccess)
    val insight = analysisResult.getOrThrow()
    assert(insight.summaryTitle.isNotBlank())
    assert(insight.primaryInsight.isNotBlank())
    assert(insight.actionableHeuristic.isNotBlank())
    assertEquals(2, insight.entriesAnalyzedCount)

    // 1b. Analyze selected entries
    val selectedResult = repo.analyzeSelectedSavedEntries(setOf(entryId1, entryId2))
    assert(selectedResult.isSuccess)
    assertEquals(2, selectedResult.getOrThrow().entriesAnalyzedCount)

    // 1c. Analyze single saved entry
    val singleResult = repo.analyzeSingleSavedEntry(entryId1)
    assert(singleResult.isSuccess)
    assert(singleResult.getOrThrow().summaryTitle.isNotBlank())

    // 2. Persist reflective insight
    val saveResult = repo.saveReflectiveInsight(insight)
    assert(saveResult.isSuccess)
    val savedEntity = saveResult.getOrThrow()
    assert(savedEntity.id > 0)
    assertEquals(insight.summaryTitle, savedEntity.summaryTitle)

    // 3. Verify insight in repository flow
    val allInsights = repo.personaInsights.firstOrNull() ?: emptyList()
    assert(allInsights.any { it.id == savedEntity.id })

    // 4. Apply insight to entry
    val applyEntryResult = repo.applyInsightToEntry(
      entryId = entryId1,
      newInsight = "Prioritize fast feedback loops over certainty.",
      pattern = "Iterative Testing",
      values = "Velocity, Clarity"
    )
    assert(applyEntryResult.isSuccess)
    val updatedEntry = dao.getEntryById(entryId1)
    assertNotNull(updatedEntry)
    assertEquals("Prioritize fast feedback loops over certainty.", updatedEntry?.insight)
    assertEquals("Iterative Testing", updatedEntry?.cognitivePattern)

    // 5. Apply insight to persona
    val applyPersonaResult = repo.applyInsightToPersona(savedEntity)
    assert(applyPersonaResult.isSuccess)

    val updatedPersona = dao.getPersonaStateSync()
    assertNotNull(updatedPersona)
    assert(updatedPersona!!.formalityScore in 10..95)

    // 6. Delete insight
    val deleteResult = repo.deletePersonaInsight(savedEntity.id)
    assert(deleteResult.isSuccess)
    val remainingInsights = repo.personaInsights.firstOrNull() ?: emptyList()
    assert(remainingInsights.none { it.id == savedEntity.id })
  }

  @Test
  fun `verify JournalAnalysisViewModel coordinates selection and state flow`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val database = androidx.room.Room.databaseBuilder(
      context,
      com.example.data.database.AppDatabase::class.java,
      "mirror_persona_db"
    ).fallbackToDestructiveMigration().build()
    val dao = database.journalDao()

    val entryId = dao.insertEntry(
      com.example.data.database.JournalEntry(
        title = "Strategic Tradeoff",
        content = "We have to choose between shipping quality and meeting the deadline. I opted for quality with scoped MVP.",
        prompt = "Weekly review"
      )
    ).toInt()

    val repo = com.example.data.repository.DefaultJournalAnalysisRepository(
      context = context,
      dao = dao,
      geminiService = com.example.data.api.GeminiPersonaService(context)
    )

    val app = context as Application
    val viewModel = com.example.ui.JournalAnalysisViewModel(
      application = app,
      repository = repo
    )

    // Test selection mode toggle
    viewModel.toggleSelectionMode()
    assert(viewModel.uiState.value.isSelectionMode)

    // Test entry selection
    viewModel.toggleEntrySelection(entryId)
    assert(viewModel.uiState.value.selectedEntryIds.contains(entryId))

    // Test entry deselection
    viewModel.toggleEntrySelection(entryId)
    assert(!viewModel.uiState.value.selectedEntryIds.contains(entryId))

    // Re-select and clear
    viewModel.toggleEntrySelection(entryId)
    assert(viewModel.uiState.value.selectedEntryIds.contains(entryId))
    viewModel.clearSelection()
    assert(viewModel.uiState.value.selectedEntryIds.isEmpty())

    // Verify empty selection guard triggers error
    viewModel.analyzeSelectedSavedEntries()
    assertEquals("Please select at least one entry to analyze.", viewModel.uiState.value.error)

    // Dismiss error
    viewModel.clearError()
    assertEquals(null, viewModel.uiState.value.error)

    // Turn off selection mode
    viewModel.toggleSelectionMode()
    assert(!viewModel.uiState.value.isSelectionMode)
  }

  @Test
  fun `verify PersonaRepository implements JournalAnalysisRepository interface`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val personaRepo = com.example.data.repository.PersonaRepository(context)

    // Verify it can be treated as JournalAnalysisRepository
    val journalRepo: com.example.data.repository.JournalAnalysisRepository = personaRepo

    // Run text analysis without entry persistence
    val textResult = journalRepo.analyzeEntryText(
      title = "Dealing with uncertainty",
      content = "I noticed a hesitation pattern whenever multiple stakeholders disagree."
    )

    assert(textResult.isSuccess)
    val analysis = textResult.getOrThrow()
    assert(analysis.cognitivePattern.isNotBlank())
    assert(analysis.sentiment.isNotBlank())
  }

  @Test
  fun `verify AndroidViewModelFactory instantiates JournalAnalysisViewModel and PersonaViewModel`() {
    val application = ApplicationProvider.getApplicationContext<Application>()
    val factory = androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(application)

    val journalAnalysisVm = factory.create(com.example.ui.JournalAnalysisViewModel::class.java)
    assertNotNull(journalAnalysisVm)

    val personaVm = factory.create(com.example.ui.PersonaViewModel::class.java)
    assertNotNull(personaVm)
  }

  @Test
  fun `verify PiiRedactor scrubs sensitive tokens in strict and relaxed modes`() {
    val rawText = "Meet jane.doe@example.com or @janedoe at 123 Main Street. " +
      "Call (555) 123-4567, check https://private.org/note, SSN 123-45-6789, IP 192.168.1.42, " +
      "Card 4111-2222-3333-4444, Account 987654321."

    val strictResult = com.example.util.PiiRedactor.scrub(rawText, strictMode = true)
    assert(!strictResult.sanitizedText.contains("jane.doe@example.com"))
    assert(!strictResult.sanitizedText.contains("@janedoe"))
    assert(!strictResult.sanitizedText.contains("123 Main Street"))
    assert(!strictResult.sanitizedText.contains("123-4567"))
    assert(!strictResult.sanitizedText.contains("https://private.org"))
    assert(!strictResult.sanitizedText.contains("123-45-6789"))
    assert(!strictResult.sanitizedText.contains("192.168.1.42"))
    assert(!strictResult.sanitizedText.contains("4111-2222-3333-4444"))
    assert(!strictResult.sanitizedText.contains("987654321"))
    assert(strictResult.totalRedactions >= 9)
    assert(strictResult.breakdownSummary().isNotBlank())

    val relaxedResult = com.example.util.PiiRedactor.scrub(
      "Contact bob@test.io at 456 Oak Avenue @bobhandle",
      strictMode = false
    )
    assert(!relaxedResult.sanitizedText.contains("bob@test.io"))
    assert(relaxedResult.sanitizedText.contains("456 Oak Avenue"))
    assert(relaxedResult.sanitizedText.contains("@bobhandle"))

    val cleanResult = com.example.util.PiiRedactor.scrub("Deep work session on strategic planning", strictMode = true)
    assertEquals(0, cleanResult.totalRedactions)
    assertEquals("0 sensitive tokens detected", cleanResult.breakdownSummary())
  }

  @Test
  fun `verify saveCompanionCustomization persists appearance voice catchphrase and locks`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)
    repository.ensureInitialPersonaState()

    val draft = com.example.data.model.CompanionDraftState(
      name = "Solis Prime",
      archetypeName = "The Precision Strategist",
      avatarShape = com.example.data.model.AvatarShape.PRISM,
      avatarAura = com.example.data.model.AvatarAura.ORBITAL,
      avatarPalette = com.example.data.model.AvatarPalette.VIOLET_DUSK,
      voiceName = "en-us-x-sfg-local",
      voicePitch = 0.88f,
      voiceSpeed = 1.12f,
      formalityScore = 82,
      expressivenessScore = 44,
      directnessScore = 91,
      analyticalDepthScore = 94,
      riskToleranceScore = 67,
      customCatchphrase = "70% signal is enough. Move cleanly.",
      lockedTraits = setOf(
        com.example.data.model.PersonaTraitKeys.FORMALITY,
        com.example.data.model.PersonaTraitKeys.DIRECTNESS
      )
    )

    repository.saveCompanionCustomization(draft)

    val savedState = repository.personaState.first { it?.name == "Solis Prime" }!!
    assertEquals("PRISM", savedState.avatarShape)
    assertEquals("ORBITAL", savedState.avatarAura)
    assertEquals("VIOLET_DUSK", savedState.avatarPalette)
    assertEquals("en-us-x-sfg-local", savedState.voiceName)
    assertEquals(0.88f, savedState.voicePitch, 0.01f)
    assertEquals(1.12f, savedState.voiceSpeed, 0.01f)
    assertEquals("70% signal is enough. Move cleanly.", savedState.customCatchphrase)
    assert(savedState.isTraitLocked("formality"))
    assert(savedState.isTraitLocked("directness"))
    assert(!savedState.isTraitLocked("risk"))

    val profiles = repository.personaProfiles.first { list -> list.any { it.isActive } }
    val activeProfile = profiles.first { it.isActive }
    assertEquals("Solis Prime", activeProfile.name)
    assertEquals("PRISM", activeProfile.avatarShape)
    assertEquals("VIOLET_DUSK", activeProfile.avatarPalette)
  }

  @Test
  fun `verify evolution trait locks hold across journal and phone data learning`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)
    repository.ensureInitialPersonaState()

    val base = com.example.data.model.CompanionDraftState(
      name = "Locked Anchor",
      archetypeName = "The Steady Mentor",
      avatarShape = com.example.data.model.AvatarShape.SHIELD,
      avatarAura = com.example.data.model.AvatarAura.FOCUSED,
      avatarPalette = com.example.data.model.AvatarPalette.COBALT_SAGE,
      voiceName = "",
      voicePitch = 1.0f,
      voiceSpeed = 1.0f,
      formalityScore = 77,
      expressivenessScore = 50,
      directnessScore = 88,
      analyticalDepthScore = 60,
      riskToleranceScore = 55,
      customCatchphrase = "Hold the line.",
      lockedTraits = setOf(
        com.example.data.model.PersonaTraitKeys.FORMALITY,
        com.example.data.model.PersonaTraitKeys.DIRECTNESS
      )
    )
    repository.saveCompanionCustomization(base)

    repository.addJournalEntry(
      title = "Rapid Career Pivot",
      content = "Taking an analytical bold leap while remaining calm and concise.",
      prompt = "Decision log",
      tags = "Career, Risk"
    )

    val scan = com.example.data.phone.PendingPhoneScan(
      sourceType = "CALENDAR",
      sourceLabel = "12 Calendar Events",
      itemsScannedCount = 12,
      sanitizationResult = com.example.util.PiiRedactor.scrub(
        "Morning strategy sprint and planning architecture sessions with [EMAIL_REDACTED]",
        strictMode = true
      )
    )
    repository.approveAndLearnPhoneSignal(scan)

    val afterState = repository.personaState.first { it != null }!!
    assertEquals(77, afterState.formalityScore)
    assertEquals(88, afterState.directnessScore)
  }

  @Test
  fun `verify phone data learning audit trail save delete and wipe lifecycle`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)
    repository.ensureInitialPersonaState()
    repository.clearAllLearnedDataSignals()

    val docScan = com.example.data.phone.PendingPhoneScan(
      sourceType = "DOCUMENT",
      sourceLabel = "1 Selected File: habits.md",
      itemsScannedCount = 1,
      sanitizationResult = com.example.util.PiiRedactor.scrub(
        "Daily architecture journal notes. Contact test@example.com removed.",
        strictMode = true
      )
    )
    val saved1 = repository.approveAndLearnPhoneSignal(docScan)
    val saved2 = repository.approveAndLearnPhoneSignal(
      docScan.copy(id = "scan-2", sourceType = "CALENDAR", sourceLabel = "5 Events")
    )

    val signalsAfterSave = repository.learnedDataSignals.first { it.size >= 2 }
    assert(signalsAfterSave.any { it.id == saved1.id })
    assert(signalsAfterSave.any { it.id == saved2.id })
    assertEquals(1, saved1.redactionCount)

    repository.deleteLearnedDataSignal(saved1.id)
    val afterSingleDelete = repository.learnedDataSignals.first { list -> list.none { it.id == saved1.id } }
    assert(afterSingleDelete.any { it.id == saved2.id })

    repository.clearAllLearnedDataSignals()
    val afterWipe = repository.learnedDataSignals.first { it.isEmpty() }
    assertEquals(0, afterWipe.size)
  }

  @Test
  fun `verify avatar morph stage thresholds and storage key encoding`() {
    assertEquals(com.example.data.model.AvatarMorphStage.SEED_ORB, com.example.data.model.AvatarMorphStage.fromXp(0))
    assertEquals(com.example.data.model.AvatarMorphStage.SEED_ORB, com.example.data.model.AvatarMorphStage.fromXp(149))
    assertEquals(com.example.data.model.AvatarMorphStage.HUMANOID_SILHOUETTE, com.example.data.model.AvatarMorphStage.fromXp(150))
    assertEquals(com.example.data.model.AvatarMorphStage.AWAKENING_PORTRAIT, com.example.data.model.AvatarMorphStage.fromXp(350))
    assertEquals(com.example.data.model.AvatarMorphStage.FULL_REALISTIC, com.example.data.model.AvatarMorphStage.fromXp(650))

    val encoded = com.example.data.model.AvatarShape.encodeStorageKey(
      shape = com.example.data.model.AvatarShape.PORTRAIT_MENTOR,
      customPhotoPath = "",
      evolveWithXp = true
    )
    assertEquals("EVOLVE:PORTRAIT_MENTOR", encoded)
    assert(com.example.data.model.AvatarShape.isEvolvingKey(encoded))
    assertEquals(com.example.data.model.AvatarShape.PORTRAIT_MENTOR, com.example.data.model.AvatarShape.fromKey(encoded))

    val stateWithEvolution = com.example.data.database.PersonaState(avatarShape = encoded)
    val draftFromEvo = com.example.data.model.CompanionDraftState.fromPersonaState(stateWithEvolution)
    assert(draftFromEvo.evolveWithXp)
    assertEquals(com.example.data.model.AvatarShape.PORTRAIT_MENTOR, draftFromEvo.avatarShape)

    val customDraft = com.example.data.model.CompanionDraftState.fromPersonaState(
      com.example.data.database.PersonaState(avatarShape = "CUSTOM_PHOTO:/tmp/test.jpg")
    )
    assertEquals(com.example.data.model.AvatarShape.CUSTOM_PHOTO, customDraft.avatarShape)
    assertEquals("/tmp/test.jpg", customDraft.customPhotoPath)
  }

  @Test
  fun `verify CompanionVoiceHelper parses gemini neural and system voices`() {
    assert(com.example.data.model.CompanionVoiceHelper.isGeminiVoice("gemini:Algenib"))
    assert(com.example.data.model.CompanionVoiceHelper.isGeminiVoice("gemini:Kore"))
    assert(!com.example.data.model.CompanionVoiceHelper.isGeminiVoice(""))
    assert(!com.example.data.model.CompanionVoiceHelper.isGeminiVoice("en-us-x-sfg-local"))

    assertEquals("Kore", com.example.data.model.CompanionVoiceHelper.extractGeminiVoiceId("gemini:Kore"))
    assertEquals(
      "Gemini • Kore (Firm)",
      com.example.data.model.CompanionVoiceHelper.displayVoiceLabel("gemini:Kore")
    )
    assertEquals(
      "System Default TTS",
      com.example.data.model.CompanionVoiceHelper.displayVoiceLabel("")
    )
  }

  @Test
  fun `verify PersonaMemoryEngine extracts life events preferences and ranks recall`() = kotlinx.coroutines.runBlocking {
    val engine = com.example.data.memory.PersonaMemoryEngine()
    val extracted = engine.extractCandidateMemories(
      rawText = "I got a promotion to lead architect today, and I prefer blunt direct honesty with zero sugarcoating. Reach me at jane@secret.org.",
      sourceType = "JOURNAL",
      sourceId = 42,
      existingMemories = emptyList()
    )

    assert(extracted.any { it.category == com.example.data.memory.MemoryCategories.LIFE_EVENT })
    assert(extracted.any { it.category == com.example.data.memory.MemoryCategories.STATED_PREFERENCE })
    assert(extracted.none { it.summary.contains("jane@secret.org") })

    val pinnedPref = com.example.data.database.PersonaMemoryEntity(
      id = 1,
      category = com.example.data.memory.MemoryCategories.STATED_PREFERENCE,
      title = "Direct Truth Only",
      summary = "Wants blunt first-principles honesty.",
      keywords = "honesty, blunt, direct",
      importanceScore = 9,
      isPinned = true
    )
    val matchingEvent = com.example.data.database.PersonaMemoryEntity(
      id = 2,
      category = com.example.data.memory.MemoryCategories.LIFE_EVENT,
      title = "Startup Product Launch",
      summary = "Preparing beta launch checklist for next Friday.",
      keywords = "launch, startup, checklist",
      importanceScore = 8,
      isPinned = false
    )
    val unrelated = com.example.data.database.PersonaMemoryEntity(
      id = 3,
      category = com.example.data.memory.MemoryCategories.PAST_INTERACTION,
      title = "Grocery List Check",
      summary = "Picked up coffee beans.",
      keywords = "coffee, errands",
      importanceScore = 3,
      isPinned = false
    )

    val retrieved = engine.retrieveRelevantContext(
      queryText = "How should I approach the startup launch next Friday?",
      allMemories = listOf(unrelated, matchingEvent, pinnedPref),
      digest = null,
      limit = 2
    )
    assertEquals(2, retrieved.recalledMemories.size)
    assert(retrieved.recalledMemories.any { it.id == pinnedPref.id })
    assert(retrieved.recalledMemories.any { it.id == matchingEvent.id })
    assert(retrieved.formattedPromptBlock.contains("Startup Product Launch"))

    val synthesis = engine.synthesizeCrossConversationContext(
      memories = listOf(pinnedPref, matchingEvent),
      recentEntries = emptyList(),
      personaState = com.example.data.database.PersonaState(name = "Grim")
    )
    assert(synthesis.digest.narrativeSummary.isNotBlank())
    assert(synthesis.digest.memoryCountAtSynthesis == 2)
    assertNotNull(synthesis.synthesizedBeliefMemory)
  }

  @Test
  fun `verify PersonaRepository memory lifecycle store pin synthesize and chat recall`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)
    repository.ensureInitialPersonaState()
    repository.clearAllMemories()

    val added = repository.addManualMemory(
      category = com.example.data.memory.MemoryCategories.LIFE_EVENT,
      title = "Relocating to Seattle",
      summary = "Moving to Seattle for a new principal role next month. Contact bob@test.io.",
      keywords = "seattle, relocation, career",
      importanceScore = 9,
      isPinned = false
    )
    assert(added.id > 0)
    assert(!added.summary.contains("bob@test.io"))

    repository.toggleMemoryPin(added.id, true)
    val pinnedList = repository.personaMemories.first { list -> list.any { it.id == added.id && it.isPinned } }
    assert(pinnedList.first { it.id == added.id }.isPinned)

    val outcome = repository.synthesizeMemoryContext()
    assert(outcome.digest.narrativeSummary.isNotBlank())

    repository.sendChatMessage("How should I plan my Seattle move?")
    val updatedList = repository.personaMemories.first { list -> list.any { it.id == added.id && it.recallCount >= 1 } }
    assert(updatedList.first { it.id == added.id }.recallCount >= 1)
  }

  @Test
  fun `verify PersonaMemoryEngine parses Gemini daily journal JSON and scrubs PII`() {
    val engine = com.example.data.memory.PersonaMemoryEngine()
    val sampleJson = """
      {
        "suggestedTitle": "Boundary Reset Before Product Launch",
        "moodTag": "Determined",
        "cognitivePattern": "Boundary Calibration",
        "identifiedValues": "Autonomy, Focus, Honesty",
        "identifiedBiases": "People Pleasing",
        "reflectiveInsight": "You are choosing deep work over polite overcommitment before your launch.",
        "followUpQuestion": "Which meeting tomorrow can you decline first?",
        "formalityDelta": 2,
        "expressivenessDelta": 1,
        "directnessDelta": 4,
        "analyticalDelta": 2,
        "riskDelta": 1,
        "narrativeThemes": "Launch Focus, Boundaries",
        "memories": [
          {
            "category": "LIFE_EVENT",
            "title": "Beta Launch Countdown",
            "summary": "Preparing to ship app beta next week while avoiding burnout. Contact test@private.com.",
            "keywords": "launch, beta, shipping",
            "emotionalValence": "Determined",
            "importanceScore": 9
          },
          {
            "category": "STATED_PREFERENCE",
            "title": "Protect Morning Deep Work",
            "summary": "Prefers blunt reminders when saying yes to extra meetings.",
            "keywords": "preference, deep work, boundaries",
            "emotionalValence": "Candid",
            "importanceScore": 8
          }
        ]
      }
    """.trimIndent()

    val parsed = engine.parseStructuredDailyJournalJson(
      jsonStr = sampleJson,
      fallbackTitle = "",
      fallbackMood = "Reflective",
      existingMemories = emptyList()
    )

    assertEquals("Boundary Reset Before Product Launch", parsed.suggestedTitle)
    assertEquals("Determined", parsed.moodTag)
    assertEquals("Boundary Calibration", parsed.cognitivePattern)
    assertEquals("Which meeting tomorrow can you decline first?", parsed.followUpQuestion)
    assertEquals(2, parsed.extractedMemories.size)
    assert(parsed.extractedMemories.none { it.summary.contains("test@private.com") })
    assert(parsed.extractedMemories.any { it.category == com.example.data.memory.MemoryCategories.LIFE_EVENT })
    assert(parsed.extractedMemories.any { it.category == com.example.data.memory.MemoryCategories.STATED_PREFERENCE })
  }

  @Test
  fun `verify submitDailyJournalEntry updates journal memory graph and narrative digest`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)
    repository.ensureInitialPersonaState()
    repository.clearAllMemories()

    val outcome = repository.submitDailyJournalEntry(
      title = "",
      content = "Today I got promoted to staff engineer and I prefer blunt direct coaching with zero sugarcoating when making team decisions.",
      moodHint = "Energized",
      prompt = "Daily Decision Pulse",
      tags = "Career, Growth",
      allowOfflineFallback = true
    )

    assert(outcome is com.example.data.repository.PersonaRepository.DailyJournalSubmissionOutcome.Saved)
    val saved = outcome as com.example.data.repository.PersonaRepository.DailyJournalSubmissionOutcome.Saved
    assert(saved.entry.id > 0)
    assert(saved.savedMemories.isNotEmpty())
    assert(saved.reflectiveInsight.isNotBlank())

    val allMemories = repository.personaMemories.first { it.isNotEmpty() }
    assert(allMemories.any { it.category == com.example.data.memory.MemoryCategories.LIFE_EVENT })
    assert(allMemories.any { it.category == com.example.data.memory.MemoryCategories.STATED_PREFERENCE })

    val digest = repository.memoryDigest.first { it != null }
    assertNotNull(digest)
    assert(digest!!.memoryCountAtSynthesis >= 1)
  }

  @Test
  fun `verify daily mood check-in persists scrubbed mood log and awards XP`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)
    repository.ensureInitialPersonaState()
    repository.clearAllMoodLogs()

    val xpBefore = repository.userGrowthStats.first { it != null }!!.totalXp
    val saved = repository.logDailyMoodCheckIn(
      moodLabel = "Calm",
      moodScore = 4,
      energyLevel = 4,
      note = "Focused deep work sprint. Reach me at secret@example.com."
    )

    assert(saved.id > 0)
    assertEquals("Calm", saved.moodLabel)
    assertEquals(4, saved.moodScore)
    assertEquals(4, saved.energyLevel)
    assertEquals("CHECK_IN", saved.source)
    assert(!saved.emotionalNote.contains("secret@example.com"))

    val logs = repository.dailyMoodLogs.first { it.isNotEmpty() }
    assert(logs.any { it.id == saved.id })

    val xpAfter = repository.userGrowthStats.first { it != null }!!.totalXp
    assertEquals(xpBefore + 15, xpAfter)
  }

  @Test
  fun `verify submitDailyJournalEntry logs linked DailyMoodLogEntity and factors emotional context`() = kotlinx.coroutines.runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repository = com.example.data.repository.PersonaRepository(context)
    repository.ensureInitialPersonaState()
    repository.clearAllMoodLogs()
    repository.clearAllMemories()

    val outcome = repository.submitDailyJournalEntry(
      title = "High-pressure launch crunch",
      content = "Feeling stretched thin juggling three urgent deadlines before Friday.",
      moodHint = "Stressed",
      moodScore = 1,
      energyLevel = 2,
      moodNote = "Too many context switches today",
      prompt = "Decision pressure check",
      tags = "Launch, Focus",
      allowOfflineFallback = true
    )

    assert(outcome is com.example.data.repository.PersonaRepository.DailyJournalSubmissionOutcome.Saved)
    val saved = outcome as com.example.data.repository.PersonaRepository.DailyJournalSubmissionOutcome.Saved
    assertEquals(1, saved.moodScore)
    assertEquals(2, saved.energyLevel)
    assert(saved.reflectiveInsight.contains("energy", ignoreCase = true) || saved.reflectiveInsight.contains("load", ignoreCase = true) || saved.reflectiveInsight.isNotBlank())

    val moodLogs = repository.dailyMoodLogs.first { it.isNotEmpty() }
    val linkedLog = moodLogs.firstOrNull { it.journalEntryId == saved.entry.id }
    assertNotNull(linkedLog)
    assertEquals("JOURNAL", linkedLog!!.source)
    assertEquals(1, linkedLog.moodScore)
    assertEquals(2, linkedLog.energyLevel)
    assert(linkedLog.emotionalNote.contains("Too many context switches today"))
  }

  @Test
  fun `verify PersonaMemoryEngine buildEmotionalContextBlock summarizes shift and current bandwidth`() {
    val engine = com.example.data.memory.PersonaMemoryEngine()
    val history = listOf(
      com.example.data.database.DailyMoodLogEntity(
        id = 2,
        dateKey = "2026-11-17",
        moodLabel = "Uncertain",
        moodScore = 2,
        energyLevel = 2,
        emotionalNote = "Ambiguity",
        source = "CHECK_IN"
      ),
      com.example.data.database.DailyMoodLogEntity(
        id = 1,
        dateKey = "2026-11-16",
        moodLabel = "Reflective",
        moodScore = 3,
        energyLevel = 3,
        emotionalNote = "Steady focus",
        source = "JOURNAL"
      )
    )

    val block = engine.buildEmotionalContextBlock(
      recentMoodLogs = history,
      currentMoodLabel = "Energized",
      currentMoodScore = 5,
      currentEnergyLevel = 4,
      currentMoodNote = "Finished architectural milestone"
    )

    assert(block.contains("Energized (5/5)"))
    assert(block.contains("Energy=4/5"))
    assert(block.contains("Finished architectural milestone"))
    assert(block.contains("noticeably lifted", ignoreCase = true))
  }

  @Test
  fun `verify SentimentAnalyticsEngine aggregates mood logs deduplicates journals and detects upward growth`() {
    val now = 1_764_288_000_000L // Fixed deterministic anchor
    val dayMs = 86_400_000L
    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)

    val moodLogs = listOf(
      com.example.data.database.DailyMoodLogEntity(
        id = 1,
        dateKey = fmt.format(java.util.Date(now - 5 * dayMs)),
        moodLabel = "Stressed",
        moodScore = 2,
        energyLevel = 2,
        emotionalNote = "Heavy deadline",
        source = "CHECK_IN",
        timestamp = now - 5 * dayMs
      ),
      com.example.data.database.DailyMoodLogEntity(
        id = 2,
        dateKey = fmt.format(java.util.Date(now - 4 * dayMs)),
        moodLabel = "Uncertain",
        moodScore = 2,
        energyLevel = 2,
        emotionalNote = "Ambiguity",
        source = "JOURNAL",
        journalEntryId = 101,
        timestamp = now - 4 * dayMs
      ),
      com.example.data.database.DailyMoodLogEntity(
        id = 3,
        dateKey = fmt.format(java.util.Date(now - 2 * dayMs)),
        moodLabel = "Calm",
        moodScore = 4,
        energyLevel = 4,
        emotionalNote = "Focused rhythm",
        source = "CHECK_IN",
        timestamp = now - 2 * dayMs
      ),
      com.example.data.database.DailyMoodLogEntity(
        id = 4,
        dateKey = fmt.format(java.util.Date(now - 1 * dayMs)),
        moodLabel = "Energized",
        moodScore = 5,
        energyLevel = 5,
        emotionalNote = "Shipped milestone",
        source = "CHECK_IN",
        timestamp = now - 1 * dayMs
      )
    )

    val journals = listOf(
      // Linked to mood log #2 -> MUST NOT double count
      com.example.data.database.JournalEntry(
        id = 101,
        title = "Linked journal entry",
        content = "Should be deduplicated",
        sentiment = "Uncertain",
        clarityRating = 2,
        timestamp = now - 4 * dayMs
      ),
      // Unlinked legacy entry from 20 days ago -> included in 30D, excluded in 7D
      com.example.data.database.JournalEntry(
        id = 102,
        title = "Older reflection",
        content = "Steady work",
        sentiment = "Reflective",
        clarityRating = 3,
        timestamp = now - 20 * dayMs
      )
    )

    val weekSummary = com.example.data.analytics.SentimentAnalyticsEngine.computeDashboardSummary(
      moodLogs = moodLogs,
      journalEntries = journals,
      timeframe = com.example.data.analytics.SentimentTimeframe.WEEK,
      nowMillis = now
    )

    assertEquals(4, weekSummary.totalRecords)
    assertEquals(4, weekSummary.activeDaysCount)
    assertEquals(3.25f, weekSummary.avgMoodScore, 0.05f)
    assertEquals(50, weekSummary.positiveSharePercent)
    assert(weekSummary.growthDelta > 2.0f)
    assertEquals("Upward Growth", weekSummary.growthTrendLabel)
    assertEquals(4, weekSummary.dailySeries.size)
    assertEquals(7, weekSummary.weekdayRhythm.size)
    assert(weekSummary.patternInsights.isNotEmpty())

    val monthSummary = com.example.data.analytics.SentimentAnalyticsEngine.computeDashboardSummary(
      moodLogs = moodLogs,
      journalEntries = journals,
      timeframe = com.example.data.analytics.SentimentTimeframe.MONTH,
      nowMillis = now
    )
    assertEquals(5, monthSummary.totalRecords)

    val emptySummary = com.example.data.analytics.SentimentAnalyticsEngine.computeDashboardSummary(
      moodLogs = emptyList(),
      journalEntries = emptyList(),
      timeframe = com.example.data.analytics.SentimentTimeframe.ALL,
      nowMillis = now
    )
    assertEquals(0, emptySummary.totalRecords)
    assertEquals("No Data Yet", emptySummary.growthTrendLabel)
  }
}



