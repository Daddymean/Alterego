package com.example.data.cloud

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface CloudUiState<out T> {
    data object Loading : CloudUiState<Nothing>
    data class Success<T>(val data: T) : CloudUiState<T>
    data class Error(val message: String) : CloudUiState<Nothing>
}

@Keep
@IgnoreExtraProperties
data class UserCloudProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val activePersonaName: String = "",
    val activeArchetype: String = "",
    val evolutionStage: String = "",
    val totalXp: Long = 0L,
    val currentStreak: Long = 0L,
    val reflectionsCount: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudJournalEntry(
    @DocumentId val id: String = "",
    val userId: String = "",
    val localId: Long = 0L,
    val title: String = "",
    val content: String = "",
    val prompt: String = "",
    val decisionTags: String = "",
    val cognitivePattern: String = "",
    val sentiment: String = "Reflective",
    val insight: String = "",
    val clarityRating: Long = 3L,
    val recordedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudMoodLog(
    @DocumentId val id: String = "",
    val userId: String = "",
    val localId: Long = 0L,
    val dateKey: String = "",
    val moodLabel: String = "Reflective",
    val moodScore: Long = 3L,
    val energyLevel: Long = 3L,
    val emotionalNote: String = "",
    val source: String = "CHECK_IN",
    val recordedAtMillis: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class CloudPersonaMemory(
    @DocumentId val id: String = "",
    val userId: String = "",
    val localId: Long = 0L,
    val category: String = "PAST_INTERACTION",
    val title: String = "",
    val summary: String = "",
    val keywords: String = "",
    val emotionalValence: String = "Reflective",
    val importanceScore: Long = 6L,
    val pinned: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class CloudBackupSnapshot(
    val profile: UserCloudProfile?,
    val journalEntries: List<CloudJournalEntry>,
    val moodLogs: List<CloudMoodLog>,
    val memories: List<CloudPersonaMemory>
)
