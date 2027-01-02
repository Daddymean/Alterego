package com.example.data.cloud

import android.content.Context
import com.example.R
import com.example.data.database.DailyMoodLogEntity
import com.example.data.database.JournalEntry
import com.example.data.database.PersonaMemoryEntity
import com.example.data.database.PersonaState
import com.example.data.database.UserGrowthStats
import com.example.util.CloudRuntime
import com.example.util.LocalVaultProfile
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class FirestoreCloudRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    private val session = CloudRuntime.session.value

    init {
        CloudRuntime.registerFirestore(db)
    }

    /**
     * Central Local-mode guard: every Firestore read, listener and write in this
     * repository calls this before touching Firestore. Throws when Local Vault
     * Profile is active (or the build has no Firebase config).
     */
    private fun requireCloudMode() {
        if (LocalVaultProfile.isCloudBlockedForProcess()) {
            throw LocalModeCloudAccessException()
        }
        check(session == CloudRuntime.session.value) {
            "This cloud session has ended. Reopen cloud sync to continue."
        }
    }

    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            throw IllegalStateException("User must be signed in with Google before accessing Firestore.")
        }
        return uid
    }

    private fun userDocRef(userId: String) = db.collection("users").document(userId)

    fun observeUserProfile(userId: String): Flow<UserCloudProfile?> = flow {
        requireCloudMode()
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user profile read." }
        val path = "users/$uid"
        emitAll(
            userDocRef(uid)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserCloudProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeJournalEntries(userId: String): Flow<List<CloudJournalEntry>> = flow {
        requireCloudMode()
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user journal read." }
        val path = "users/$uid/journalEntries"
        emitAll(
            userDocRef(uid)
                .collection("journalEntries")
                .orderBy("recordedAtMillis", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudJournalEntry::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMoodLogs(userId: String): Flow<List<CloudMoodLog>> = flow {
        requireCloudMode()
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user mood log read." }
        val path = "users/$uid/moodLogs"
        emitAll(
            userDocRef(uid)
                .collection("moodLogs")
                .orderBy("recordedAtMillis", Query.Direction.DESCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudMoodLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMemories(userId: String): Flow<List<CloudPersonaMemory>> = flow {
        requireCloudMode()
        val uid = requireUserId()
        check(uid == userId) { "Signed-in user mismatch; refusing cross-user memory read." }
        val path = "users/$uid/memories"
        emitAll(
            userDocRef(uid)
                .collection("memories")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        CloudPersonaMemory::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun upsertUserProfile(
        displayName: String,
        persona: PersonaState?,
        stats: UserGrowthStats?
    ): Result<Unit> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            requireCloudMode()
            val uid = requireUserId()
            val docRef = userDocRef(uid)
            docPath = docRef.path

            val safeDisplayName = displayName.trim().ifBlank { "Mirror Explorer" }.take(80)
            val safePersonaName = (persona?.name ?: "Mirror Self").trim().ifBlank { "Mirror Self" }.take(80)
            val safeArchetype = (persona?.archetypeName ?: "Mirror Baseline").trim().ifBlank { "Mirror Baseline" }.take(80)
            val safeStage = (persona?.evolutionStage ?: "Seed Baseline").trim().ifBlank { "Seed Baseline" }.take(80)
            val safeXp = (stats?.totalXp ?: 120).coerceIn(0, 10_000_000).toLong()
            val safeStreak = (stats?.currentStreak ?: 1).coerceIn(0, 10_000).toLong()
            val safeReflections = (stats?.reflectionsCount ?: 0).coerceIn(0, 100_000).toLong()

            val existingSnap = docRef.get().await()
            if (existingSnap.exists()) {
                val updatePayload = mapOf(
                    "displayName" to safeDisplayName,
                    "activePersonaName" to safePersonaName,
                    "activeArchetype" to safeArchetype,
                    "evolutionStage" to safeStage,
                    "totalXp" to safeXp,
                    "currentStreak" to safeStreak,
                    "reflectionsCount" to safeReflections,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.update(updatePayload).await()
            } else {
                val createPayload = mapOf(
                    "userId" to uid,
                    "displayName" to safeDisplayName,
                    "activePersonaName" to safePersonaName,
                    "activeArchetype" to safeArchetype,
                    "evolutionStage" to safeStage,
                    "totalXp" to safeXp,
                    "currentStreak" to safeStreak,
                    "reflectionsCount" to safeReflections,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(createPayload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun syncJournalEntriesToCloud(entries: List<JournalEntry>): Result<Int> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/journalEntries"
        return try {
            requireCloudMode()
            val uid = requireUserId()
            val colRef = userDocRef(uid).collection("journalEntries")
            var syncedCount = 0

            for (entry in entries) {
                requireCloudMode()
                val safeContent = entry.content.trim().take(10_000)
                if (safeContent.isEmpty()) continue

                val docId = "entry_${entry.id.coerceAtLeast(0)}"
                val docRef = colRef.document(docId)
                docPath = docRef.path

                val safeTitle = entry.title.trim().take(200)
                val safePrompt = entry.prompt.trim().take(300)
                val safeTags = entry.decisionTags.trim().take(300)
                val safePattern = entry.cognitivePattern.trim().take(200)
                val safeSentiment = entry.sentiment.trim().ifBlank { "Reflective" }.take(80)
                val safeInsight = entry.insight.trim().take(4000)
                val safeClarity = entry.clarityRating.coerceIn(1, 5).toLong()
                val safeRecordedAt = entry.timestamp.coerceIn(0L, 9_999_999_999_999L)
                val safeLocalId = entry.id.coerceIn(0, 10_000_000).toLong()

                val existingSnap = docRef.get().await()
                if (existingSnap.exists()) {
                    docRef.update(
                        mapOf(
                            "localId" to safeLocalId,
                            "title" to safeTitle,
                            "content" to safeContent,
                            "prompt" to safePrompt,
                            "decisionTags" to safeTags,
                            "cognitivePattern" to safePattern,
                            "sentiment" to safeSentiment,
                            "insight" to safeInsight,
                            "clarityRating" to safeClarity,
                            "recordedAtMillis" to safeRecordedAt,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    docRef.set(
                        mapOf(
                            "userId" to uid,
                            "localId" to safeLocalId,
                            "title" to safeTitle,
                            "content" to safeContent,
                            "prompt" to safePrompt,
                            "decisionTags" to safeTags,
                            "cognitivePattern" to safePattern,
                            "sentiment" to safeSentiment,
                            "insight" to safeInsight,
                            "clarityRating" to safeClarity,
                            "recordedAtMillis" to safeRecordedAt,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                syncedCount++
            }
            Result.success(syncedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun syncMoodLogsToCloud(logs: List<DailyMoodLogEntity>): Result<Int> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/moodLogs"
        return try {
            requireCloudMode()
            val uid = requireUserId()
            val colRef = userDocRef(uid).collection("moodLogs")
            var syncedCount = 0

            for (log in logs) {
                requireCloudMode()
                val docId = "mood_${log.id.coerceAtLeast(0)}"
                val docRef = colRef.document(docId)
                docPath = docRef.path

                val safeLocalId = log.id.coerceIn(0, 10_000_000).toLong()
                val safeDateKey = log.dateKey.trim().ifBlank { "2026-01-01" }.take(20)
                val safeLabel = log.moodLabel.trim().ifBlank { "Reflective" }.take(80)
                val safeMoodScore = log.moodScore.coerceIn(1, 5).toLong()
                val safeEnergy = log.energyLevel.coerceIn(1, 5).toLong()
                val safeNote = log.emotionalNote.trim().take(1000)
                val safeSource = if (log.source == "JOURNAL") "JOURNAL" else "CHECK_IN"
                val safeRecordedAt = log.timestamp.coerceIn(0L, 9_999_999_999_999L)

                val existingSnap = docRef.get().await()
                if (existingSnap.exists()) {
                    docRef.update(
                        mapOf(
                            "localId" to safeLocalId,
                            "dateKey" to safeDateKey,
                            "moodLabel" to safeLabel,
                            "moodScore" to safeMoodScore,
                            "energyLevel" to safeEnergy,
                            "emotionalNote" to safeNote,
                            "source" to safeSource,
                            "recordedAtMillis" to safeRecordedAt,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    docRef.set(
                        mapOf(
                            "userId" to uid,
                            "localId" to safeLocalId,
                            "dateKey" to safeDateKey,
                            "moodLabel" to safeLabel,
                            "moodScore" to safeMoodScore,
                            "energyLevel" to safeEnergy,
                            "emotionalNote" to safeNote,
                            "source" to safeSource,
                            "recordedAtMillis" to safeRecordedAt,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                syncedCount++
            }
            Result.success(syncedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun syncMemoriesToCloud(memories: List<PersonaMemoryEntity>): Result<Int> {
        var docPath = "users/${auth.currentUser?.uid ?: "unauthenticated"}/memories"
        return try {
            requireCloudMode()
            val uid = requireUserId()
            val colRef = userDocRef(uid).collection("memories")
            var syncedCount = 0

            val allowedCategories = setOf(
                "PAST_INTERACTION",
                "STATED_PREFERENCE",
                "LIFE_EVENT",
                "SYNTHESIZED_BELIEF"
            )

            for (memory in memories) {
                requireCloudMode()
                val safeTitle = memory.title.trim().take(200)
                val safeSummary = memory.summary.trim().take(2000)
                if (safeTitle.isEmpty() || safeSummary.isEmpty()) continue

                val docId = "memory_${memory.id.coerceAtLeast(0)}"
                val docRef = colRef.document(docId)
                docPath = docRef.path

                val safeLocalId = memory.id.coerceIn(0, 10_000_000).toLong()
                val safeCategory = if (memory.category in allowedCategories) memory.category else "PAST_INTERACTION"
                val safeKeywords = memory.keywords.trim().take(500)
                val safeValence = memory.emotionalValence.trim().take(80)
                val safeImportance = memory.importanceScore.coerceIn(1, 10).toLong()
                val safePinned = memory.isPinned

                val existingSnap = docRef.get().await()
                if (existingSnap.exists()) {
                    docRef.update(
                        mapOf(
                            "localId" to safeLocalId,
                            "category" to safeCategory,
                            "title" to safeTitle,
                            "summary" to safeSummary,
                            "keywords" to safeKeywords,
                            "emotionalValence" to safeValence,
                            "importanceScore" to safeImportance,
                            "pinned" to safePinned,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    docRef.set(
                        mapOf(
                            "userId" to uid,
                            "localId" to safeLocalId,
                            "category" to safeCategory,
                            "title" to safeTitle,
                            "summary" to safeSummary,
                            "keywords" to safeKeywords,
                            "emotionalValence" to safeValence,
                            "importanceScore" to safeImportance,
                            "pinned" to safePinned,
                            "createdAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
                syncedCount++
            }
            Result.success(syncedCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docPath)
            Result.failure(e)
        }
    }

    suspend fun fetchAllCloudSnapshot(userId: String): Result<CloudBackupSnapshot> {
        var currentPath = "users/$userId"
        return try {
            requireCloudMode()
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch; refusing cross-user restore." }
            val userRef = userDocRef(uid)

            val profileSnap = userRef.get().await()
            val profile = if (profileSnap.exists()) {
                profileSnap.toObject(
                    UserCloudProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            } else {
                null
            }

            currentPath = "users/$uid/journalEntries"
            val journalEntries = userRef
                .collection("journalEntries")
                .orderBy("recordedAtMillis", Query.Direction.DESCENDING)
                .get()
                .await()
                .toObjects(
                    CloudJournalEntry::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )

            currentPath = "users/$uid/moodLogs"
            val moodLogs = userRef
                .collection("moodLogs")
                .orderBy("recordedAtMillis", Query.Direction.DESCENDING)
                .get()
                .await()
                .toObjects(
                    CloudMoodLog::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )

            currentPath = "users/$uid/memories"
            val memories = userRef
                .collection("memories")
                .get()
                .await()
                .toObjects(
                    CloudPersonaMemory::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )

            Result.success(
                CloudBackupSnapshot(
                    profile = profile,
                    journalEntries = journalEntries,
                    moodLogs = moodLogs,
                    memories = memories
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.LIST, currentPath)
            Result.failure(e)
        }
    }
}

/** Thrown when Firestore access is attempted while Local Vault Profile is active. */
class LocalModeCloudAccessException : IllegalStateException("Cloud access is disabled in Local Vault Profile.")
