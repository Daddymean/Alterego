package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.api.ReflectiveJournalInsight
import com.example.data.database.ChatMessage
import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.DecisionSimulation
import com.example.data.database.GrowthStrategy
import com.example.data.database.JournalEntry
import com.example.data.database.LearnedDataSignalEntity
import com.example.data.database.PersonaMemoryDigestEntity
import com.example.data.database.PersonaMemoryEntity
import com.example.data.database.PersonaState
import com.example.data.model.CompanionDraftState
import com.example.data.phone.PendingPhoneScan
import com.example.data.repository.PersonaRepository
import com.example.util.TtsManager
import com.example.util.TtsVoiceOption
import com.example.util.VoicePlaybackUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface MemorySynthesisUiState {
    data object Idle : MemorySynthesisUiState
    data object Synthesizing : MemorySynthesisUiState
    data class Success(val message: String) : MemorySynthesisUiState
    data class Error(val message: String) : MemorySynthesisUiState
}

sealed interface DailyJournalUiState {
    data object Idle : DailyJournalUiState
    data object ParsingWithGemini : DailyJournalUiState
    data class ParsedSuccess(
        val entry: JournalEntry,
        val reflectiveInsight: String,
        val followUpQuestion: String,
        val savedMemories: List<PersonaMemoryEntity>,
        val cognitivePattern: String,
        val sentiment: String,
        val moodScore: Int,
        val energyLevel: Int,
        val usedCloudGemini: Boolean
    ) : DailyJournalUiState

    data class Error(
        val message: String,
        val pendingTitle: String,
        val pendingContent: String,
        val pendingMoodHint: String,
        val pendingMoodScore: Int,
        val pendingEnergyLevel: Int,
        val pendingMoodNote: String,
        val pendingPrompt: String,
        val pendingTags: String,
        val pendingSourcePromptId: Int?
    ) : DailyJournalUiState
}

class PersonaViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]) {
                    "Application must be provided in CreationExtras to instantiate PersonaViewModel"
                }
                PersonaViewModel(app)
            }
        }
    }

    val repository = PersonaRepository(application)
    val ttsManager = TtsManager(application)

    val availableTtsVoices: StateFlow<List<TtsVoiceOption>> = ttsManager.availableVoices
    val isTtsSpeaking: StateFlow<Boolean> = ttsManager.isSpeaking
    val isTtsSynthesizing: StateFlow<Boolean> = ttsManager.isSynthesizing
    val ttsVoiceUiState: StateFlow<VoicePlaybackUiState> = ttsManager.voiceUiState
    val ttsVoiceError: StateFlow<String?> = ttsManager.voiceError

    val personaState: StateFlow<PersonaState?> = repository.personaState.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val personaProfiles: StateFlow<List<com.example.data.database.PersonaProfile>> = repository.personaProfiles.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val userGrowthStats: StateFlow<com.example.data.database.UserGrowthStats?> = repository.userGrowthStats.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val dailyQuests: StateFlow<List<com.example.data.database.DailyQuest>> = repository.dailyQuests.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val journalEntries: StateFlow<List<JournalEntry>> = repository.journalEntries.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val chatMessages: StateFlow<List<ChatMessage>> = repository.chatMessages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val decisionSimulations: StateFlow<List<DecisionSimulation>> = repository.decisionSimulations.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val growthStrategies: StateFlow<List<GrowthStrategy>> = repository.growthStrategies.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val personaInsights: StateFlow<List<com.example.data.database.PersonaInsightEntity>> = repository.personaInsights.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val latestPersonaInsight: StateFlow<com.example.data.database.PersonaInsightEntity?> = repository.latestPersonaInsight.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val dynamicPrompts: StateFlow<List<com.example.data.database.DynamicPromptEntity>> = repository.dynamicPrompts.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val activeDynamicPrompts: StateFlow<List<com.example.data.database.DynamicPromptEntity>> = repository.activeDynamicPrompts.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val bookmarkedDynamicPrompts: StateFlow<List<com.example.data.database.DynamicPromptEntity>> = repository.bookmarkedDynamicPrompts.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val completedDynamicPrompts: StateFlow<List<com.example.data.database.DynamicPromptEntity>> = repository.completedDynamicPrompts.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _isForgingPrompts = MutableStateFlow(false)
    val isForgingPrompts: StateFlow<Boolean> = _isForgingPrompts.asStateFlow()

    private val _promptFocusMode = MutableStateFlow("ALL")
    val promptFocusMode: StateFlow<String> = _promptFocusMode.asStateFlow()

    private val _promptDepthTier = MutableStateFlow("ALL")
    val promptDepthTier: StateFlow<String> = _promptDepthTier.asStateFlow()

    private val _reframingPromptId = MutableStateFlow<Int?>(null)
    val reframingPromptId: StateFlow<Int?> = _reframingPromptId.asStateFlow()

    private val _isGenkitProcessing = MutableStateFlow(false)
    val isGenkitProcessing: StateFlow<Boolean> = _isGenkitProcessing.asStateFlow()

    private val _genkitStatusMessage = MutableStateFlow("Idle")
    val genkitStatusMessage: StateFlow<String> = _genkitStatusMessage.asStateFlow()

    private val _genkitProgressValue = MutableStateFlow(0f)
    val genkitProgressValue: StateFlow<Float> = _genkitProgressValue.asStateFlow()

    private val _genkitError = MutableStateFlow<String?>(null)
    val genkitError: StateFlow<String?> = _genkitError.asStateFlow()

    private val _isAnalyzing = MutableStateFlow(false)
    val isAnalyzing: StateFlow<Boolean> = _isAnalyzing.asStateFlow()

    private val _reflectiveJournalInsight = MutableStateFlow<ReflectiveJournalInsight?>(null)
    val reflectiveJournalInsight: StateFlow<ReflectiveJournalInsight?> = _reflectiveJournalInsight.asStateFlow()

    private val _isAnalyzingSavedJournal = MutableStateFlow(false)
    val isAnalyzingSavedJournal: StateFlow<Boolean> = _isAnalyzingSavedJournal.asStateFlow()

    private val _journalAnalysisStatus = MutableStateFlow("")
    val journalAnalysisStatus: StateFlow<String> = _journalAnalysisStatus.asStateFlow()

    private val _isGeneratingSim = MutableStateFlow(false)
    val isGeneratingSim: StateFlow<Boolean> = _isGeneratingSim.asStateFlow()

    private val _imageAnalysisResult = MutableStateFlow<String?>(null)
    val imageAnalysisResult: StateFlow<String?> = _imageAnalysisResult.asStateFlow()

    private val _isImageAnalyzing = MutableStateFlow(false)
    val isImageAnalyzing: StateFlow<Boolean> = _isImageAnalyzing.asStateFlow()

    private val _searchQueryResult = MutableStateFlow<String?>(null)
    val searchQueryResult: StateFlow<String?> = _searchQueryResult.asStateFlow()

    private val _isSearchLoading = MutableStateFlow(false)
    val isSearchLoading: StateFlow<Boolean> = _isSearchLoading.asStateFlow()

    private val _generatedPrompts = MutableStateFlow<List<com.example.data.api.GeneratedPromptResult>>(emptyList())
    val generatedPrompts: StateFlow<List<com.example.data.api.GeneratedPromptResult>> = _generatedPrompts.asStateFlow()

    private val _isGeneratingPrompts = MutableStateFlow(false)
    val isGeneratingPrompts: StateFlow<Boolean> = _isGeneratingPrompts.asStateFlow()

    private val _isCalibratingBlueprint = MutableStateFlow(false)
    val isCalibratingBlueprint: StateFlow<Boolean> = _isCalibratingBlueprint.asStateFlow()

    private val _synthesizedBlueprint = MutableStateFlow<com.example.data.api.PersonaBlueprintResult?>(null)
    val synthesizedBlueprint: StateFlow<com.example.data.api.PersonaBlueprintResult?> = _synthesizedBlueprint.asStateFlow()

    private val _isBootstrappingWizard = MutableStateFlow(false)
    val isBootstrappingWizard: StateFlow<Boolean> = _isBootstrappingWizard.asStateFlow()

    private val _bootstrappedResult = MutableStateFlow<com.example.data.api.PersonaBootstrapResult?>(null)
    val bootstrappedResult: StateFlow<com.example.data.api.PersonaBootstrapResult?> = _bootstrappedResult.asStateFlow()

    val learnedDataSignals: StateFlow<List<LearnedDataSignalEntity>> = repository.learnedDataSignals.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _pendingPhoneScan = MutableStateFlow<PendingPhoneScan?>(null)
    val pendingPhoneScan: StateFlow<PendingPhoneScan?> = _pendingPhoneScan.asStateFlow()

    private val _isScanningPhoneData = MutableStateFlow(false)
    val isScanningPhoneData: StateFlow<Boolean> = _isScanningPhoneData.asStateFlow()

    private val _isLearningFromPhoneData = MutableStateFlow(false)
    val isLearningFromPhoneData: StateFlow<Boolean> = _isLearningFromPhoneData.asStateFlow()

    private val _strictPiiRedaction = MutableStateFlow(true)
    val strictPiiRedaction: StateFlow<Boolean> = _strictPiiRedaction.asStateFlow()

    private val _requireReviewBeforeLearning = MutableStateFlow(true)
    val requireReviewBeforeLearning: StateFlow<Boolean> = _requireReviewBeforeLearning.asStateFlow()

    private val _phoneLearningFeedback = MutableStateFlow<String?>(null)
    val phoneLearningFeedback: StateFlow<String?> = _phoneLearningFeedback.asStateFlow()

    val personaMemories: StateFlow<List<PersonaMemoryEntity>> = repository.personaMemories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val memoryDigest: StateFlow<PersonaMemoryDigestEntity?> = repository.memoryDigest.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    private val _memoryUiState = MutableStateFlow<MemorySynthesisUiState>(MemorySynthesisUiState.Idle)
    val memoryUiState: StateFlow<MemorySynthesisUiState> = _memoryUiState.asStateFlow()

    private val _dailyJournalUiState = MutableStateFlow<DailyJournalUiState>(DailyJournalUiState.Idle)
    val dailyJournalUiState: StateFlow<DailyJournalUiState> = _dailyJournalUiState.asStateFlow()

    val dailyMoodLogs: StateFlow<List<DailyMoodLogEntity>> = repository.dailyMoodLogs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _moodFeedbackMessage = MutableStateFlow<String?>(null)
    val moodFeedbackMessage: StateFlow<String?> = _moodFeedbackMessage.asStateFlow()

    init {
        viewModelScope.launch {
            repository.ensureInitialPersonaState()
            fetchPersonalizedPrompts()
        }
        viewModelScope.launch {
            personaState.filterNotNull().collect { state ->
                ttsManager.applyVoiceConfig(
                    voiceName = state.voiceName,
                    pitch = state.voicePitch,
                    speed = state.voiceSpeed,
                    archetypeNote = "${state.archetypeName}: ${state.communicationBio.take(60)}"
                )
            }
        }
    }

    fun bootstrapPersonaFromWizard(
        input: com.example.data.api.PersonaWizardInput,
        onSuccess: (com.example.data.api.PersonaBootstrapResult) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isBootstrappingWizard.value = true
            try {
                val result = repository.bootstrapPersonaFromWizard(input)
                _bootstrappedResult.value = result
                onSuccess(result)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isBootstrappingWizard.value = false
            }
        }
    }

    fun applyBootstrappedPersona(
        result: com.example.data.api.PersonaBootstrapResult,
        input: com.example.data.api.PersonaWizardInput,
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repository.applyBootstrappedPersona(result, input)
            fetchPersonalizedPrompts()
            onComplete()
        }
    }

    fun resetBootstrappedPersona() {
        _bootstrappedResult.value = null
    }

    fun calibratePersonaBlueprint(
        input: com.example.data.api.PersonaCalibrationInput,
        onSuccess: (com.example.data.api.PersonaBlueprintResult) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isCalibratingBlueprint.value = true
            try {
                val result = repository.calibratePersonaBlueprint(input)
                _synthesizedBlueprint.value = result
                onSuccess(result)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isCalibratingBlueprint.value = false
            }
        }
    }

    fun applySynthesizedBlueprint(
        blueprint: com.example.data.api.PersonaBlueprintResult,
        rawDayInLife: String,
        onComplete: () -> Unit = {}
    ) {
        viewModelScope.launch {
            repository.applySynthesizedBlueprint(blueprint, rawDayInLife)
            fetchPersonalizedPrompts()
            onComplete()
        }
    }

    fun resetSynthesizedBlueprint() {
        _synthesizedBlueprint.value = null
    }

    fun fetchPersonalizedPrompts() {
        viewModelScope.launch {
            _isGeneratingPrompts.value = true
            try {
                val prompts = repository.generatePersonalizedJournalPrompts()
                _generatedPrompts.value = prompts
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isGeneratingPrompts.value = false
            }
        }
    }

    fun runGenkitJournalSynthesis(
        onSuccess: (com.example.data.database.PersonaInsightEntity) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isGenkitProcessing.value = true
            _genkitError.value = null
            _genkitProgressValue.value = 0.05f
            _genkitStatusMessage.value = "Initializing Firebase Genkit Pipeline..."
            try {
                val insightEntity = repository.executeGenkitJournalInsightFlow { stepMsg, progress ->
                    _genkitStatusMessage.value = stepMsg
                    _genkitProgressValue.value = progress
                }
                _genkitStatusMessage.value = "Synthesis Complete!"
                _genkitProgressValue.value = 1.0f
                onSuccess(insightEntity)
            } catch (e: Exception) {
                _genkitError.value = "Genkit Pipeline Failed: ${e.localizedMessage ?: "Unknown error"}"
                e.printStackTrace()
            } finally {
                _isGenkitProcessing.value = false
            }
        }
    }

    fun deletePersonaInsight(id: Int) {
        viewModelScope.launch {
            repository.deletePersonaInsight(id)
        }
    }

    fun applyGenkitInsightToPersona(insight: com.example.data.database.PersonaInsightEntity, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            repository.applyGenkitInsightToPersona(insight)
            onComplete()
        }
    }

    fun addGrowthStrategyFromPrompt(promptResult: com.example.data.api.GeneratedPromptResult) {
        viewModelScope.launch {
            repository.addGrowthStrategyFromPrompt(promptResult)
        }
    }

    fun setPromptFocusMode(mode: String) {
        _promptFocusMode.value = mode
    }

    fun setPromptDepthTier(tier: String) {
        _promptDepthTier.value = tier
    }

    fun forgeDynamicPrompts(focusMode: String? = null, depthTier: String? = null) {
        viewModelScope.launch {
            _isForgingPrompts.value = true
            try {
                val mode = focusMode ?: _promptFocusMode.value
                val tier = depthTier ?: _promptDepthTier.value
                repository.forgeDynamicPrompts(mode, tier)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isForgingPrompts.value = false
            }
        }
    }

    fun togglePromptBookmark(id: Int, isBookmarked: Boolean) {
        viewModelScope.launch {
            repository.togglePromptBookmark(id, isBookmarked)
        }
    }

    fun reframeDynamicPrompt(
        promptId: Int,
        reframeMethod: String,
        onSuccess: (com.example.data.api.AlternativeAngleResult) -> Unit = {}
    ) {
        viewModelScope.launch {
            _reframingPromptId.value = promptId
            try {
                val result = repository.reframeDynamicPrompt(promptId, reframeMethod)
                onSuccess(result)
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _reframingPromptId.value = null
            }
        }
    }

    fun convertDynamicPromptToGrowthStrategy(prompt: com.example.data.database.DynamicPromptEntity) {
        viewModelScope.launch {
            repository.convertDynamicPromptToGrowthStrategy(prompt)
        }
    }

    fun deleteDynamicPrompt(id: Int) {
        viewModelScope.launch {
            repository.deleteDynamicPrompt(id)
        }
    }

    fun addJournalEntry(
        title: String,
        content: String,
        prompt: String,
        tags: String,
        sourcePromptId: Int? = null,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _isAnalyzing.value = true
            try {
                repository.addJournalEntry(title, content, prompt, tags, sourcePromptId)
                onSuccess()
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun submitDailyThought(
        title: String,
        content: String,
        moodHint: String,
        moodScore: Int = 3,
        energyLevel: Int = 3,
        moodNote: String = "",
        prompt: String,
        tags: String,
        sourcePromptId: Int? = null,
        onSaved: () -> Unit = {}
    ) {
        if (content.isBlank()) return
        viewModelScope.launch {
            _isAnalyzing.value = true
            _dailyJournalUiState.value = DailyJournalUiState.ParsingWithGemini
            try {
                when (
                    val outcome = repository.submitDailyJournalEntry(
                        title = title,
                        content = content,
                        moodHint = moodHint,
                        moodScore = moodScore,
                        energyLevel = energyLevel,
                        moodNote = moodNote,
                        prompt = prompt,
                        tags = tags,
                        sourcePromptId = sourcePromptId,
                        allowOfflineFallback = false
                    )
                ) {
                    is PersonaRepository.DailyJournalSubmissionOutcome.Saved -> {
                        _dailyJournalUiState.value = DailyJournalUiState.ParsedSuccess(
                            entry = outcome.entry,
                            reflectiveInsight = outcome.reflectiveInsight,
                            followUpQuestion = outcome.followUpQuestion,
                            savedMemories = outcome.savedMemories,
                            cognitivePattern = outcome.cognitivePattern,
                            sentiment = outcome.sentiment,
                            moodScore = outcome.moodScore,
                            energyLevel = outcome.energyLevel,
                            usedCloudGemini = outcome.usedCloudGemini
                        )
                        onSaved()
                    }
                    is PersonaRepository.DailyJournalSubmissionOutcome.AiFailure -> {
                        _dailyJournalUiState.value = DailyJournalUiState.Error(
                            message = outcome.errorMessage,
                            pendingTitle = title,
                            pendingContent = content,
                            pendingMoodHint = moodHint,
                            pendingMoodScore = moodScore,
                            pendingEnergyLevel = energyLevel,
                            pendingMoodNote = moodNote,
                            pendingPrompt = prompt,
                            pendingTags = tags,
                            pendingSourcePromptId = sourcePromptId
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _dailyJournalUiState.value = DailyJournalUiState.Error(
                    message = e.localizedMessage ?: "Failed to parse daily reflection with Gemini.",
                    pendingTitle = title,
                    pendingContent = content,
                    pendingMoodHint = moodHint,
                    pendingMoodScore = moodScore,
                    pendingEnergyLevel = energyLevel,
                    pendingMoodNote = moodNote,
                    pendingPrompt = prompt,
                    pendingTags = tags,
                    pendingSourcePromptId = sourcePromptId
                )
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun saveDailyThoughtOffline(
        title: String,
        content: String,
        moodHint: String,
        moodScore: Int = 3,
        energyLevel: Int = 3,
        moodNote: String = "",
        prompt: String,
        tags: String,
        sourcePromptId: Int? = null,
        onSaved: () -> Unit = {}
    ) {
        if (content.isBlank()) return
        viewModelScope.launch {
            _isAnalyzing.value = true
            _dailyJournalUiState.value = DailyJournalUiState.ParsingWithGemini
            try {
                val outcome = repository.submitDailyJournalEntry(
                    title = title,
                    content = content,
                    moodHint = moodHint,
                    moodScore = moodScore,
                    energyLevel = energyLevel,
                    moodNote = moodNote,
                    prompt = prompt,
                    tags = tags,
                    sourcePromptId = sourcePromptId,
                    allowOfflineFallback = true
                )
                if (outcome is PersonaRepository.DailyJournalSubmissionOutcome.Saved) {
                    _dailyJournalUiState.value = DailyJournalUiState.ParsedSuccess(
                        entry = outcome.entry,
                        reflectiveInsight = outcome.reflectiveInsight,
                        followUpQuestion = outcome.followUpQuestion,
                        savedMemories = outcome.savedMemories,
                        cognitivePattern = outcome.cognitivePattern,
                        sentiment = outcome.sentiment,
                        moodScore = outcome.moodScore,
                        energyLevel = outcome.energyLevel,
                        usedCloudGemini = outcome.usedCloudGemini
                    )
                    onSaved()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _dailyJournalUiState.value = DailyJournalUiState.Error(
                    message = e.localizedMessage ?: "Failed to save local draft.",
                    pendingTitle = title,
                    pendingContent = content,
                    pendingMoodHint = moodHint,
                    pendingMoodScore = moodScore,
                    pendingEnergyLevel = energyLevel,
                    pendingMoodNote = moodNote,
                    pendingPrompt = prompt,
                    pendingTags = tags,
                    pendingSourcePromptId = sourcePromptId
                )
            } finally {
                _isAnalyzing.value = false
            }
        }
    }

    fun clearDailyJournalResult() {
        _dailyJournalUiState.value = DailyJournalUiState.Idle
    }

    fun logDailyMoodCheckIn(
        moodLabel: String,
        moodScore: Int,
        energyLevel: Int,
        note: String = ""
    ) {
        viewModelScope.launch {
            try {
                repository.logDailyMoodCheckIn(
                    moodLabel = moodLabel,
                    moodScore = moodScore,
                    energyLevel = energyLevel,
                    note = note,
                    source = "CHECK_IN"
                )
                _moodFeedbackMessage.value = "Logged $moodLabel ($moodScore/5) • +15 XP"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _moodFeedbackMessage.value = e.localizedMessage ?: "Unable to log mood check-in."
            }
        }
    }

    fun deleteMoodLog(id: Int) {
        viewModelScope.launch {
            repository.deleteMoodLog(id)
        }
    }

    fun clearMoodFeedback() {
        _moodFeedbackMessage.value = null
    }

    fun analyzeSavedJournalEntries(limit: Int? = null) {
        viewModelScope.launch {
            _isAnalyzingSavedJournal.value = true
            _journalAnalysisStatus.value = "Analyzing saved reflections with Gemini reasoning API..."
            try {
                val result = repository.analyzeRecentSavedEntries(limit ?: 5)
                val insight = result.getOrThrow()
                _reflectiveJournalInsight.value = insight
                _journalAnalysisStatus.value = "Synthesis complete: ${insight.summaryTitle}"
            } catch (e: Exception) {
                _journalAnalysisStatus.value = "Analysis error: ${e.localizedMessage}"
            } finally {
                _isAnalyzingSavedJournal.value = false
            }
        }
    }

    fun analyzeSingleSavedJournalEntry(entryId: Int) {
        viewModelScope.launch {
            _isAnalyzingSavedJournal.value = true
            _journalAnalysisStatus.value = "Conducting deep cognitive reflection on entry..."
            try {
                val result = repository.analyzeSingleSavedEntry(entryId)
                val insight = result.getOrThrow()
                _reflectiveJournalInsight.value = insight
                _journalAnalysisStatus.value = "Analysis complete: ${insight.summaryTitle}"
            } catch (e: Exception) {
                _journalAnalysisStatus.value = "Analysis error: ${e.localizedMessage}"
            } finally {
                _isAnalyzingSavedJournal.value = false
            }
        }
    }

    fun saveReflectiveInsightToHistory(insight: ReflectiveJournalInsight) {
        viewModelScope.launch {
            repository.saveReflectiveInsight(insight)
        }
    }

    fun clearReflectiveInsight() {
        _reflectiveJournalInsight.value = null
        _journalAnalysisStatus.value = ""
    }

    fun sendChatMessage(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch {
            repository.sendChatMessage(text)
        }
    }

    fun speakText(text: String) {
        ttsManager.speak(text)
    }

    fun speakWithSystemFallback(text: String) {
        ttsManager.speakWithSystemFallback(text)
    }

    fun clearTtsError() {
        ttsManager.clearError()
    }

    fun previewCompanionVoice(text: String, voiceName: String, pitch: Float, speed: Float) {
        ttsManager.speakWithConfig(text, voiceName, pitch, speed)
    }

    fun refreshTtsVoices() {
        ttsManager.refreshAvailableVoices()
    }

    fun stopSpeech() {
        ttsManager.stop()
    }

    fun addManualMemory(
        category: String,
        title: String,
        summary: String,
        keywords: String,
        importanceScore: Int = 7,
        isPinned: Boolean = false
    ) {
        viewModelScope.launch {
            try {
                repository.addManualMemory(category, title, summary, keywords, importanceScore, isPinned)
                _memoryUiState.value = MemorySynthesisUiState.Success("Memory stored safely (+15 XP).")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _memoryUiState.value = MemorySynthesisUiState.Error(e.localizedMessage ?: "Failed to save memory.")
            }
        }
    }

    fun toggleMemoryPin(id: Int, isPinned: Boolean) {
        viewModelScope.launch {
            repository.toggleMemoryPin(id, isPinned)
        }
    }

    fun deleteMemory(id: Int) {
        viewModelScope.launch {
            repository.deleteMemory(id)
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch {
            repository.clearAllMemories()
            _memoryUiState.value = MemorySynthesisUiState.Success("Memory graph cleared.")
        }
    }

    fun synthesizeMemoryContext() {
        viewModelScope.launch {
            _memoryUiState.value = MemorySynthesisUiState.Synthesizing
            try {
                val outcome = repository.synthesizeMemoryContext()
                val engineNote = if (outcome.usedCloudGemini) "Gemini longitudinal synthesis updated" else "On-device context synthesis updated"
                _memoryUiState.value = MemorySynthesisUiState.Success("$engineNote (+30 XP).")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _memoryUiState.value = MemorySynthesisUiState.Error(e.localizedMessage ?: "Memory synthesis failed.")
            }
        }
    }

    fun clearMemoryUiState() {
        _memoryUiState.value = MemorySynthesisUiState.Idle
    }

    fun saveCompanionCustomization(draft: CompanionDraftState, onSaved: () -> Unit = {}) {
        viewModelScope.launch {
            repository.saveCompanionCustomization(draft)
            ttsManager.applyVoiceConfig(
                voiceName = draft.voiceName,
                pitch = draft.voicePitch,
                speed = draft.voiceSpeed,
                archetypeNote = "${draft.archetypeName}: ${draft.customCatchphrase.take(60)}"
            )
            _demoNotification.value = "${draft.name} customization saved! (+25 XP)"
            onSaved()
        }
    }

    fun importCustomAvatarPhoto(uri: Uri, onImported: (String) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val savedPath = runCatching {
                val appContext = getApplication<Application>()
                val rawBitmap = if (android.os.Build.VERSION.SDK_INT < 28) {
                    @Suppress("DEPRECATION")
                    android.provider.MediaStore.Images.Media.getBitmap(appContext.contentResolver, uri)
                } else {
                    val source = android.graphics.ImageDecoder.createSource(appContext.contentResolver, uri)
                    android.graphics.ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                        decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    }
                }
                val maxSide = 512f
                val scale = minOf(maxSide / rawBitmap.width.coerceAtLeast(1), maxSide / rawBitmap.height.coerceAtLeast(1), 1f)
                val targetW = (rawBitmap.width * scale).toInt().coerceAtLeast(1)
                val targetH = (rawBitmap.height * scale).toInt().coerceAtLeast(1)
                val scaled = if (scale < 1f) {
                    Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
                } else {
                    rawBitmap
                }
                val dir = java.io.File(appContext.filesDir, "companion_avatars").apply { mkdirs() }
                val outFile = java.io.File(dir, "avatar_${System.currentTimeMillis()}.jpg")
                java.io.FileOutputStream(outFile).use { fos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                }
                if (scaled !== rawBitmap) scaled.recycle()
                rawBitmap.recycle()
                outFile.absolutePath
            }.getOrNull()

            if (!savedPath.isNullOrBlank()) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onImported(savedPath)
                }
            }
        }
    }

    fun hasCalendarPermission(): Boolean = repository.phoneDataCollector.hasCalendarPermission()

    fun setStrictPiiRedaction(enabled: Boolean) {
        _strictPiiRedaction.value = enabled
    }

    fun setRequireReviewBeforeLearning(enabled: Boolean) {
        _requireReviewBeforeLearning.value = enabled
    }

    fun dismissPhoneLearningFeedback() {
        _phoneLearningFeedback.value = null
    }

    fun scanCalendarRhythm() {
        viewModelScope.launch {
            _isScanningPhoneData.value = true
            _phoneLearningFeedback.value = null
            val res = repository.phoneDataCollector.scanCalendarRhythm(_strictPiiRedaction.value)
            _isScanningPhoneData.value = false
            res.onSuccess { scan ->
                if (_requireReviewBeforeLearning.value) {
                    _pendingPhoneScan.value = scan
                } else {
                    learnFromScanInternal(scan)
                }
            }.onFailure { err ->
                _phoneLearningFeedback.value = err.localizedMessage ?: "Calendar scan failed."
            }
        }
    }

    fun scanSelectedDocuments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isScanningPhoneData.value = true
            _phoneLearningFeedback.value = null
            val res = repository.phoneDataCollector.scanSelectedDocuments(uris, _strictPiiRedaction.value)
            _isScanningPhoneData.value = false
            res.onSuccess { scan ->
                if (_requireReviewBeforeLearning.value) {
                    _pendingPhoneScan.value = scan
                } else {
                    learnFromScanInternal(scan)
                }
            }.onFailure { err ->
                _phoneLearningFeedback.value = err.localizedMessage ?: "Unable to read selected document."
            }
        }
    }

    fun scanSelectedVisualNote(uri: Uri) {
        viewModelScope.launch {
            _isScanningPhoneData.value = true
            _phoneLearningFeedback.value = null
            val res = repository.phoneDataCollector.prepareVisualNoteForReview(uri)
            _isScanningPhoneData.value = false
            res.onSuccess { scan ->
                if (_requireReviewBeforeLearning.value) {
                    _pendingPhoneScan.value = scan
                } else {
                    learnFromScanInternal(scan)
                }
            }.onFailure { err ->
                _phoneLearningFeedback.value = err.localizedMessage ?: "Unable to process visual note."
            }
        }
    }

    fun approvePendingPhoneScan() {
        val scan = _pendingPhoneScan.value ?: return
        viewModelScope.launch {
            learnFromScanInternal(scan)
        }
    }

    private suspend fun learnFromScanInternal(scan: PendingPhoneScan) {
        _isLearningFromPhoneData.value = true
        try {
            val saved = repository.approveAndLearnPhoneSignal(scan)
            _pendingPhoneScan.value = null
            _phoneLearningFeedback.value = "Learned from ${saved.sourceType.lowercase()} safely (${saved.redactionCount} PII items scrubbed, +40 XP)."
        } catch (e: Exception) {
            _phoneLearningFeedback.value = "Synthesis failed: ${e.localizedMessage}"
        } finally {
            _isLearningFromPhoneData.value = false
        }
    }

    fun discardPendingPhoneScan() {
        _pendingPhoneScan.value = null
        _phoneLearningFeedback.value = "Scan discarded. No phone data was stored or sent."
    }

    fun deleteLearnedSignal(id: Int) {
        viewModelScope.launch {
            repository.deleteLearnedDataSignal(id)
            _phoneLearningFeedback.value = "Removed learned phone signal."
        }
    }

    fun wipeAllLearnedPhoneData() {
        viewModelScope.launch {
            _pendingPhoneScan.value = null
            repository.clearAllLearnedDataSignals()
            _phoneLearningFeedback.value = "All learned phone signals wiped from local vault."
        }
    }

    fun generateNewSimulation() {
        viewModelScope.launch {
            _isGeneratingSim.value = true
            try {
                repository.generateNewSimulation()
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isGeneratingSim.value = false
            }
        }
    }

    fun submitUserSimulationChoice(simId: Int, choice: String) {
        viewModelScope.launch {
            repository.submitUserSimulationChoice(simId, choice)
        }
    }

    fun updateStrategyCompletion(id: Int, isCompleted: Boolean, notes: String) {
        viewModelScope.launch {
            repository.updateStrategyCompletion(id, isCompleted, notes)
        }
    }

    fun updatePersonaManual(formality: Int, expressiveness: Int, directness: Int, analytical: Int, risk: Int) {
        viewModelScope.launch {
            repository.updatePersonaManual(formality, expressiveness, directness, analytical, risk)
        }
    }

    fun analyzeImageDecision(bitmap: Bitmap, prompt: String) {
        viewModelScope.launch {
            _isImageAnalyzing.value = true
            try {
                val currentP = personaState.value ?: PersonaState()
                val result = repository.geminiService.analyzeImageDecision(bitmap, prompt, currentP)
                _imageAnalysisResult.value = result
            } catch (e: Exception) {
                _imageAnalysisResult.value = "Image analysis error: ${e.localizedMessage}"
            } finally {
                _isImageAnalyzing.value = false
            }
        }
    }

    fun executeSearchGroundedQuery(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _isSearchLoading.value = true
            try {
                val res = repository.geminiService.searchGroundedDecisionQuery(query)
                _searchQueryResult.value = res
            } catch (e: Exception) {
                _searchQueryResult.value = "Search error: ${e.localizedMessage}"
            } finally {
                _isSearchLoading.value = false
            }
        }
    }

    fun deleteJournalEntry(id: Int) {
        viewModelScope.launch {
            repository.deleteJournalEntry(id)
        }
    }

    fun clearChatHistory() {
        viewModelScope.launch {
            repository.clearChatHistory()
        }
    }

    private val _isGeneratingDomainPersona = MutableStateFlow(false)
    val isGeneratingDomainPersona: StateFlow<Boolean> = _isGeneratingDomainPersona.asStateFlow()

    fun switchActivePersonaProfile(profileId: Int) {
        viewModelScope.launch {
            repository.switchActivePersonaProfile(profileId)
        }
    }

    fun createCustomDomainPersona(domainCategory: String, prompt: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            _isGeneratingDomainPersona.value = true
            try {
                repository.createCustomDomainPersona(domainCategory, prompt)
                onSuccess()
            } catch (e: Exception) {
                e.printStackTrace()
            } finally {
                _isGeneratingDomainPersona.value = false
            }
        }
    }

    fun toggleDevilsAdvocate(enabled: Boolean) {
        viewModelScope.launch {
            repository.toggleDevilsAdvocate(enabled)
        }
    }

    fun updatePersonaBiasSensitivity(sunkCost: Int, overconfidence: Int, lossAversion: Int) {
        viewModelScope.launch {
            repository.updatePersonaBiasSensitivity(sunkCost, overconfidence, lossAversion)
        }
    }

    fun updateCustomNeuralHeuristic(heuristicText: String) {
        viewModelScope.launch {
            repository.updateCustomNeuralHeuristic(heuristicText)
        }
    }

    fun claimDailyQuest(questId: Int) {
        viewModelScope.launch {
            repository.claimQuest(questId)
        }
    }

    fun getCognitiveBadges(
        stats: com.example.data.database.UserGrowthStats?,
        entriesCount: Int,
        simsCount: Int,
        strategiesCount: Int,
        profilesCount: Int
    ): List<CognitiveBadge> {
        val totalXp = stats?.totalXp ?: 0
        return listOf(
            CognitiveBadge(
                id = "first_mirror",
                title = "The First Mirror",
                description = "Began cognitive calibration and recorded initial self-reflection.",
                iconName = "auto_awesome",
                isUnlocked = entriesCount >= 1 || (personaState.value?.isCalibrated == true),
                progress = if (entriesCount >= 1 || personaState.value?.isCalibrated == true) 1f else 0f,
                progressLabel = if (entriesCount >= 1 || personaState.value?.isCalibrated == true) "Completed" else "0/1 reflection"
            ),
            CognitiveBadge(
                id = "decisive_sparring",
                title = "Choice Forge Pioneer",
                description = "Tested 3+ decision simulations against AI prediction.",
                iconName = "psychology",
                isUnlocked = simsCount >= 3,
                progress = (simsCount / 3f).coerceIn(0f, 1f),
                progressLabel = "$simsCount/3 simulations"
            ),
            CognitiveBadge(
                id = "multi_mind",
                title = "Polymath Architect",
                description = "Created or switched across 2+ specialized persona domains.",
                iconName = "palette",
                isUnlocked = profilesCount >= 2 && totalXp >= 350,
                progress = if (totalXp >= 350) 1f else (totalXp / 350f).coerceIn(0f, 1f),
                progressLabel = if (totalXp >= 350) "Unlocked" else "$totalXp/350 XP"
            ),
            CognitiveBadge(
                id = "bias_buster",
                title = "Bias Immunity Master",
                description = "Completed 2+ actionable cognitive self-mastery strategies.",
                iconName = "shield",
                isUnlocked = strategiesCount >= 2,
                progress = (strategiesCount / 2f).coerceIn(0f, 1f),
                progressLabel = "$strategiesCount/2 strategies"
            ),
            CognitiveBadge(
                id = "contrarian_mind",
                title = "Dialectic Challenger",
                description = "Unlocked and sparred with Devil's Advocate contrarian mode.",
                iconName = "local_fire_department",
                isUnlocked = totalXp >= 150,
                progress = (totalXp / 150f).coerceIn(0f, 1f),
                progressLabel = if (totalXp >= 150) "Unlocked" else "$totalXp/150 XP"
            ),
            CognitiveBadge(
                id = "grand_double",
                title = "Integrated Sovereign",
                description = "Achieved 1000+ XP and forged custom neural heuristics.",
                iconName = "emoji_events",
                isUnlocked = totalXp >= 1000,
                progress = (totalXp / 1000f).coerceIn(0f, 1f),
                progressLabel = "$totalXp/1000 XP"
            )
        )
    }

    fun getLevelInfo(totalXp: Int): LevelInfo {
        return when {
            totalXp < 150 -> LevelInfo(1, "Cognitive Explorer", totalXp, 150, totalXp / 150f, "🔥 Unlock Devil's Advocate Mode at 150 XP")
            totalXp < 350 -> LevelInfo(2, "Reflective Synthesizer", totalXp - 150, 200, (totalXp - 150) / 200f, "🎭 Unlock Multi-Persona Domain Studio at 350 XP")
            totalXp < 650 -> LevelInfo(3, "Multi-Persona Architect", totalXp - 350, 300, (totalXp - 350) / 300f, "🧬 Unlock Deep Bias Sensitivity Diagnostics at 650 XP")
            totalXp < 1000 -> LevelInfo(4, "Dialectic Strategist", totalXp - 650, 350, (totalXp - 650) / 350f, "⚡ Unlock Neural Heuristic Forge at 1000 XP")
            else -> LevelInfo(5, "Grand Cognitive Double", totalXp - 1000, 500, 1.0f, "✨ Mastery Achieved! All Persona Fine-Tuning Unlocked")
        }
    }

    override fun onCleared() {
        super.onCleared()
        ttsManager.shutdown()
    }

    private val _demoNotification = MutableStateFlow<String?>(null)
    val demoNotification: StateFlow<String?> = _demoNotification.asStateFlow()

    fun dismissDemoNotification() {
        _demoNotification.value = null
    }

    fun loadBetaTestDemoData() {
        viewModelScope.launch {
            val msg = repository.loadBetaTestDemoData()
            _demoNotification.value = msg
        }
    }

    fun resetToGrimPersona() {
        viewModelScope.launch {
            repository.resetToGrimPersona()
            _demoNotification.value = "Active persona reset to Grim (Shadow Guide)."
        }
    }
}

data class CognitiveBadge(
    val id: String,
    val title: String,
    val description: String,
    val iconName: String,
    val isUnlocked: Boolean,
    val progress: Float,
    val progressLabel: String
)

data class LevelInfo(
    val level: Int,
    val title: String,
    val currentLevelXp: Int,
    val xpNeededForNextLevel: Int,
    val progressRatio: Float,
    val nextUnlockDescription: String
)
