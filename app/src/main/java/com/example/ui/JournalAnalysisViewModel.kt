package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.api.ReflectiveJournalInsight
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaInsightEntity
import com.example.data.database.PersonaState
import com.example.data.repository.DefaultJournalAnalysisRepository
import com.example.data.repository.JournalAnalysisRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AnalysisScopeType {
    ALL_SAVED,
    RECENT_5,
    SELECTED,
    SINGLE_ENTRY
}

data class JournalAnalysisUiState(
    val isAnalyzing: Boolean = false,
    val statusMessage: String = "",
    val activeScopeType: AnalysisScopeType = AnalysisScopeType.ALL_SAVED,
    val selectedEntryIds: Set<Int> = emptySet(),
    val isSelectionMode: Boolean = false,
    val currentInsight: ReflectiveJournalInsight? = null,
    val isInsightSaved: Boolean = false,
    val feedbackMessage: String? = null,
    val error: String? = null
)

class JournalAnalysisViewModel(
    application: Application,
    val repository: JournalAnalysisRepository
) : AndroidViewModel(application) {

    constructor(application: Application) : this(
        application = application,
        repository = DefaultJournalAnalysisRepository(application)
    )

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]) {
                    "Application must be provided in CreationExtras to instantiate JournalAnalysisViewModel"
                }
                JournalAnalysisViewModel(app)
            }
        }
    }

    val savedEntries: StateFlow<List<JournalEntry>> = repository.journalEntries.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val personaState: StateFlow<PersonaState?> = repository.personaState.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    val historicalInsights: StateFlow<List<PersonaInsightEntity>> = repository.personaInsights.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _uiState = MutableStateFlow(JournalAnalysisUiState())
    val uiState: StateFlow<JournalAnalysisUiState> = _uiState.asStateFlow()

    // Last operation caching for retry capability
    private var lastAnalysisAction: (() -> Unit)? = null

    fun analyzeAllSavedEntries() {
        val entries = savedEntries.value
        if (entries.isEmpty()) {
            _uiState.update {
                it.copy(
                    error = "No saved journal entries found to analyze. Please record a reflection first.",
                    isAnalyzing = false
                )
            }
            return
        }

        lastAnalysisAction = { analyzeAllSavedEntries() }

        _uiState.update {
            it.copy(
                isAnalyzing = true,
                statusMessage = "Analyzing ${entries.size} saved reflections with Gemini reasoning...",
                activeScopeType = AnalysisScopeType.ALL_SAVED,
                isInsightSaved = false,
                feedbackMessage = null,
                error = null
            )
        }

        viewModelScope.launch {
            val result = repository.analyzeAllSavedEntries()
            result.onSuccess { insight ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        currentInsight = insight,
                        statusMessage = "Synthesized ${entries.size} entries successfully",
                        error = null
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        error = "Analysis failed: ${e.localizedMessage ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun analyzeRecentSavedEntries(count: Int = 5) {
        val allEntries = savedEntries.value
        val recent = allEntries.take(count)
        if (recent.isEmpty()) {
            _uiState.update {
                it.copy(
                    error = "No saved journal entries found to analyze. Please record a reflection first.",
                    isAnalyzing = false
                )
            }
            return
        }

        lastAnalysisAction = { analyzeRecentSavedEntries(count) }

        _uiState.update {
            it.copy(
                isAnalyzing = true,
                statusMessage = "Analyzing latest ${recent.size} reflections with Gemini reasoning...",
                activeScopeType = AnalysisScopeType.RECENT_5,
                isInsightSaved = false,
                feedbackMessage = null,
                error = null
            )
        }

        viewModelScope.launch {
            val result = repository.analyzeRecentSavedEntries(count)
            result.onSuccess { insight ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        currentInsight = insight,
                        statusMessage = "Synthesized ${recent.size} recent reflections",
                        error = null
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        error = "Analysis failed: ${e.localizedMessage ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun analyzeSingleSavedEntry(entryId: Int) {
        val entry = savedEntries.value.find { it.id == entryId }
        if (entry == null) {
            _uiState.update {
                it.copy(
                    error = "Entry not found in saved records.",
                    isAnalyzing = false
                )
            }
            return
        }

        lastAnalysisAction = { analyzeSingleSavedEntry(entryId) }

        _uiState.update {
            it.copy(
                isAnalyzing = true,
                statusMessage = "Performing deep cognitive analysis on \"${entry.title}\"...",
                activeScopeType = AnalysisScopeType.SINGLE_ENTRY,
                isInsightSaved = false,
                feedbackMessage = null,
                error = null
            )
        }

        viewModelScope.launch {
            val result = repository.analyzeSingleSavedEntry(entryId)
            result.onSuccess { insight ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        currentInsight = insight,
                        statusMessage = "Reflection deep-dive generated",
                        error = null
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        error = "Analysis failed: ${e.localizedMessage ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun analyzeSelectedSavedEntries() {
        val selectedIds = _uiState.value.selectedEntryIds
        if (selectedIds.isEmpty()) {
            _uiState.update {
                it.copy(
                    error = "Please select at least one entry to analyze.",
                    isAnalyzing = false
                )
            }
            return
        }

        val selected = savedEntries.value.filter { it.id in selectedIds }
        lastAnalysisAction = { analyzeSelectedSavedEntries() }

        _uiState.update {
            it.copy(
                isAnalyzing = true,
                statusMessage = "Synthesizing ${selected.size} selected entries with Gemini reasoning...",
                activeScopeType = AnalysisScopeType.SELECTED,
                isInsightSaved = false,
                feedbackMessage = null,
                error = null
            )
        }

        viewModelScope.launch {
            val result = repository.analyzeSelectedSavedEntries(selectedIds)
            result.onSuccess { insight ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        currentInsight = insight,
                        isSelectionMode = false,
                        statusMessage = "Synthesized ${insight.entriesAnalyzedCount} selected entries",
                        error = null
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(
                        isAnalyzing = false,
                        error = "Analysis failed: ${e.localizedMessage ?: "Unknown error"}"
                    )
                }
            }
        }
    }

    fun toggleSelectionMode() {
        _uiState.update {
            val newMode = !it.isSelectionMode
            it.copy(
                isSelectionMode = newMode,
                selectedEntryIds = if (!newMode) emptySet() else it.selectedEntryIds
            )
        }
    }

    fun toggleEntrySelection(entryId: Int) {
        _uiState.update {
            val current = it.selectedEntryIds.toMutableSet()
            if (current.contains(entryId)) {
                current.remove(entryId)
            } else {
                current.add(entryId)
            }
            it.copy(selectedEntryIds = current)
        }
    }

    fun selectAllEntries() {
        val allIds = savedEntries.value.map { it.id }.toSet()
        _uiState.update {
            it.copy(selectedEntryIds = allIds, isSelectionMode = true)
        }
    }

    fun clearSelection() {
        _uiState.update {
            it.copy(selectedEntryIds = emptySet())
        }
    }

    fun saveCurrentInsightToDatabase() {
        val insight = _uiState.value.currentInsight ?: return
        viewModelScope.launch {
            val result = repository.saveReflectiveInsight(insight)
            result.onSuccess {
                _uiState.update {
                    it.copy(
                        isInsightSaved = true,
                        feedbackMessage = "+50 XP earned! Insight saved to your Persona Insights history."
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(error = "Failed to save insight: ${e.localizedMessage}")
                }
            }
        }
    }

    fun applyInsightToSourceEntry(entryId: Int) {
        val insight = _uiState.value.currentInsight ?: return
        viewModelScope.launch {
            val result = repository.applyInsightToEntry(
                entryId = entryId,
                newInsight = insight.primaryInsight,
                pattern = insight.recurringCognitivePatterns.firstOrNull(),
                values = insight.identifiedCoreValues.joinToString(", ")
            )
            result.onSuccess {
                _uiState.update {
                    it.copy(feedbackMessage = "Updated journal entry #${entryId} with reflective insight.")
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(error = "Failed to update entry: ${e.localizedMessage}")
                }
            }
        }
    }

    fun applyInsightToActivePersona() {
        val insight = _uiState.value.currentInsight ?: return
        viewModelScope.launch {
            val entityResult = repository.saveReflectiveInsight(insight)
            entityResult.onSuccess { entity ->
                repository.applyInsightToPersona(entity)
                _uiState.update {
                    it.copy(
                        isInsightSaved = true,
                        feedbackMessage = "Active persona adapted with synthesized scores & growth challenge."
                    )
                }
            }.onFailure { e ->
                _uiState.update {
                    it.copy(error = "Failed to adapt persona: ${e.localizedMessage}")
                }
            }
        }
    }

    fun dismissInsight() {
        _uiState.update {
            it.copy(currentInsight = null, isInsightSaved = false, feedbackMessage = null, error = null)
        }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun retry() {
        lastAnalysisAction?.invoke()
    }
}
