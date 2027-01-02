package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.cloud.CloudJournalEntry
import com.example.data.cloud.CloudMoodLog
import com.example.data.cloud.CloudPersonaMemory
import com.example.data.cloud.CloudUiState
import com.example.data.cloud.FirestoreCloudRepository
import com.example.data.cloud.UserCloudProfile
import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.JournalDao
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaMemoryEntity
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.example.util.LocalVaultProfile
import kotlinx.coroutines.withContext

data class CloudSyncActionUiState(
    val isSyncing: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class CloudSyncViewModel(
    private val cloudRepository: FirestoreCloudRepository,
    private val localDao: JournalDao,
    private val currentUserId: String,
    private val userDisplayName: String
) : ViewModel() {

    private val cloudJobs = mutableListOf<Job>()

    // Strong reference held by this ViewModel so the stopper cannot be garbage
    // collected while the ViewModel is alive. Unregistered in onCleared().
    private val stopForLocalMode: () -> Unit = { stopCloudOperations() }

    init {
        LocalVaultProfile.registerCloudSyncStopper(stopForLocalMode)
    }

    override fun onCleared() {
        LocalVaultProfile.unregisterCloudSyncStopper(stopForLocalMode)
        super.onCleared()
    }

    /** Cancels in-flight cloud work (profile upsert, backup, restore) when switching to Local. */
    fun stopCloudOperations() {
        val jobs = synchronized(cloudJobs) { cloudJobs.toList().also { cloudJobs.clear() } }
        jobs.forEach { it.cancel() }
        _syncActionState.update {
            if (it.isSyncing) it.copy(isSyncing = false, statusMessage = "Cloud sync stopped: Local Vault Profile", errorMessage = null) else it
        }
    }

    val cloudProfileState: StateFlow<CloudUiState<UserCloudProfile?>> =
        cloudRepository.observeUserProfile(currentUserId)
            .map<UserCloudProfile?, CloudUiState<UserCloudProfile?>> { CloudUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing cloud profile", rootError)
                emit(CloudUiState.Error(rootError.message ?: "Failed to load cloud profile"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudUiState.Loading
            )

    val cloudJournalsState: StateFlow<CloudUiState<List<CloudJournalEntry>>> =
        cloudRepository.observeJournalEntries(currentUserId)
            .map<List<CloudJournalEntry>, CloudUiState<List<CloudJournalEntry>>> { CloudUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing cloud journals", rootError)
                emit(CloudUiState.Error(rootError.message ?: "Failed to load cloud journals"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudUiState.Loading
            )

    val cloudMoodsState: StateFlow<CloudUiState<List<CloudMoodLog>>> =
        cloudRepository.observeMoodLogs(currentUserId)
            .map<List<CloudMoodLog>, CloudUiState<List<CloudMoodLog>>> { CloudUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing cloud moods", rootError)
                emit(CloudUiState.Error(rootError.message ?: "Failed to load cloud mood logs"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudUiState.Loading
            )

    val cloudMemoriesState: StateFlow<CloudUiState<List<CloudPersonaMemory>>> =
        cloudRepository.observeMemories(currentUserId)
            .map<List<CloudPersonaMemory>, CloudUiState<List<CloudPersonaMemory>>> { CloudUiState.Success(it) }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing cloud memories", rootError)
                emit(CloudUiState.Error(rootError.message ?: "Failed to load cloud memories"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
                initialValue = CloudUiState.Loading
            )

    private val _syncActionState = MutableStateFlow(CloudSyncActionUiState())
    val syncActionState: StateFlow<CloudSyncActionUiState> = _syncActionState.asStateFlow()

    init {
        ensureCloudProfileInitialized()
    }

    private fun ensureCloudProfileInitialized() {
        synchronized(cloudJobs) { cloudJobs.removeAll { it.isCompleted } }
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val persona = withContext(Dispatchers.IO) { localDao.getPersonaStateSync() }
            val stats = withContext(Dispatchers.IO) { localDao.getUserGrowthStatsSync() }
            cloudRepository.upsertUserProfile(
                displayName = userDisplayName,
                persona = persona,
                stats = stats
            )
        }
        synchronized(cloudJobs) { cloudJobs.add(job) }
        job.start()
    }

    fun backupLocalDataToCloud() {
        if (_syncActionState.value.isSyncing) return
        _syncActionState.update {
            it.copy(isSyncing = true, statusMessage = "Backing up to Firebase Firestore...", errorMessage = null)
        }
        synchronized(cloudJobs) { cloudJobs.removeAll { it.isCompleted } }
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val (persona, stats, entries, moodLogs, memories) = withContext(Dispatchers.IO) {
                    LocalSnapshotData(
                        persona = localDao.getPersonaStateSync(),
                        stats = localDao.getUserGrowthStatsSync(),
                        entries = localDao.getRecentEntriesSync(200),
                        moodLogs = localDao.getRecentMoodLogsSync(200),
                        memories = localDao.getAllMemoriesSync()
                    )
                }

                val profileRes = cloudRepository.upsertUserProfile(userDisplayName, persona, stats)
                if (profileRes.isFailure) {
                    val err = profileRes.exceptionOrNull()?.localizedMessage ?: "Failed to sync profile"
                    _syncActionState.update { it.copy(isSyncing = false, statusMessage = null, errorMessage = err) }
                    return@launch
                }

                val journalRes = cloudRepository.syncJournalEntriesToCloud(entries)
                val moodRes = cloudRepository.syncMoodLogsToCloud(moodLogs)
                val memoryRes = cloudRepository.syncMemoriesToCloud(memories)

                val firstError = journalRes.exceptionOrNull()
                    ?: moodRes.exceptionOrNull()
                    ?: memoryRes.exceptionOrNull()

                if (firstError != null) {
                    _syncActionState.update {
                        it.copy(
                            isSyncing = false,
                            statusMessage = null,
                            errorMessage = firstError.localizedMessage ?: "Cloud backup failed"
                        )
                    }
                } else {
                    val jCount = journalRes.getOrDefault(0)
                    val mCount = moodRes.getOrDefault(0)
                    val memCount = memoryRes.getOrDefault(0)
                    _syncActionState.update {
                        it.copy(
                            isSyncing = false,
                            statusMessage = "Synced $jCount reflections, $mCount moods, and $memCount memories to Cloud.",
                            errorMessage = null
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _syncActionState.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = null,
                        errorMessage = e.localizedMessage ?: "Cloud backup failed"
                    )
                }
            }
        }
        synchronized(cloudJobs) { cloudJobs.add(job) }
        job.start()
    }

    fun restoreFromCloudToLocal() {
        if (_syncActionState.value.isSyncing) return
        _syncActionState.update {
            it.copy(isSyncing = true, statusMessage = "Restoring data from Firebase Firestore...", errorMessage = null)
        }
        synchronized(cloudJobs) { cloudJobs.removeAll { it.isCompleted } }
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val snapshotResult = cloudRepository.fetchAllCloudSnapshot(currentUserId)
            snapshotResult.onSuccess { snapshot ->
                val restoredSummary = withContext(Dispatchers.IO) {
                    val existingEntries = localDao.getRecentEntriesSync(500)
                    val existingEntryTimestamps = existingEntries.map { it.timestamp to it.title }.toSet()
                    var restoredJournals = 0
                    for (cj in snapshot.journalEntries) {
                        val key = cj.recordedAtMillis to cj.title
                        if (key !in existingEntryTimestamps) {
                            localDao.insertEntry(
                                JournalEntry(
                                    title = cj.title,
                                    content = cj.content,
                                    timestamp = cj.recordedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
                                    prompt = cj.prompt.ifBlank { "Free Write" },
                                    decisionTags = cj.decisionTags.ifBlank { "General" },
                                    cognitivePattern = cj.cognitivePattern.ifBlank { "Reflective" },
                                    sentiment = cj.sentiment.ifBlank { "Reflective" },
                                    insight = cj.insight,
                                    clarityRating = cj.clarityRating.toInt().coerceIn(1, 5)
                                )
                            )
                            restoredJournals++
                        }
                    }

                    val existingMoods = localDao.getRecentMoodLogsSync(500)
                    val existingMoodKeys = existingMoods.map { it.timestamp to it.moodLabel }.toSet()
                    var restoredMoods = 0
                    for (cm in snapshot.moodLogs) {
                        val key = cm.recordedAtMillis to cm.moodLabel
                        if (key !in existingMoodKeys) {
                            localDao.insertMoodLog(
                                DailyMoodLogEntity(
                                    dateKey = cm.dateKey,
                                    moodLabel = cm.moodLabel,
                                    moodScore = cm.moodScore.toInt().coerceIn(1, 5),
                                    energyLevel = cm.energyLevel.toInt().coerceIn(1, 5),
                                    emotionalNote = cm.emotionalNote,
                                    source = cm.source,
                                    timestamp = cm.recordedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
                                )
                            )
                            restoredMoods++
                        }
                    }

                    val existingMemories = localDao.getAllMemoriesSync()
                    val existingMemoryTitles = existingMemories.map { it.title.lowercase() }.toSet()
                    var restoredMemories = 0
                    for (cmem in snapshot.memories) {
                        if (cmem.title.lowercase() !in existingMemoryTitles) {
                            localDao.insertMemory(
                                PersonaMemoryEntity(
                                    category = cmem.category,
                                    title = cmem.title,
                                    summary = cmem.summary,
                                    keywords = cmem.keywords,
                                    emotionalValence = cmem.emotionalValence,
                                    importanceScore = cmem.importanceScore.toInt().coerceIn(1, 10),
                                    sourceType = "CLOUD_SYNC",
                                    isPinned = cmem.pinned
                                )
                            )
                            restoredMemories++
                        }
                    }
                    Triple(restoredJournals, restoredMoods, restoredMemories)
                }

                _syncActionState.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = "Restored ${restoredSummary.first} reflections, ${restoredSummary.second} moods, and ${restoredSummary.third} memories.",
                        errorMessage = null
                    )
                }
            }.onFailure { error ->
                _syncActionState.update {
                    it.copy(
                        isSyncing = false,
                        statusMessage = null,
                        errorMessage = error.localizedMessage ?: "Failed to restore from cloud"
                    )
                }
            }
        }
        synchronized(cloudJobs) { cloudJobs.add(job) }
        job.start()
    }

    fun clearFeedback() {
        _syncActionState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private data class LocalSnapshotData(
        val persona: com.example.data.database.PersonaState?,
        val stats: com.example.data.database.UserGrowthStats?,
        val entries: List<JournalEntry>,
        val moodLogs: List<DailyMoodLogEntity>,
        val memories: List<PersonaMemoryEntity>
    )

    private companion object {
        const val TAG = "CloudSyncVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
