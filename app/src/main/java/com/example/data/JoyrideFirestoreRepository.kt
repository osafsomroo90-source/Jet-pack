package com.example.data

import android.content.Context
import com.example.R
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class JoyrideFirestoreRepository(
    private val db: FirebaseFirestore?,
    private val auth: FirebaseAuth?
) {
    constructor(db: FirebaseFirestore) : this(db = db, auth = Firebase.auth)

    constructor(context: Context) : this(
        db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        ),
        auth = Firebase.auth
    )

    private fun requireUserId(): String =
        auth?.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    suspend fun ensureUserProfile(
        displayName: String,
        initialSettings: JoyrideSettings
    ): Result<Unit> {
        val firestore = db ?: return Result.success(Unit)
        val firebaseAuth = auth ?: return Result.success(Unit)
        var docPath = "users/${firebaseAuth.currentUser?.uid ?: "unauthenticated"}"
        return try {
            val uid = requireUserId()
            val docRef = firestore.collection("users").document(uid)
            docPath = docRef.path
            val snapshot = docRef.get().await()
            if (!snapshot.exists()) {
                val cleanName = displayName.trim().take(80).ifBlank { "Pilot" }
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to cleanName,
                    "autoSpeakReplies" to initialSettings.autoSpeakReplies,
                    "includeScreenContext" to initialSettings.includeScreenContext,
                    "includeAccessibilityTree" to initialSettings.includeAccessibilityTree,
                    "totalSessions" to 0L,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val firestore = db
        if (firestore == null || userId.isBlank()) {
            emit(null)
            return@flow
        }
        val docRef = firestore.collection("users").document(userId)
        docRef.snapshots()
            .map { snapshot ->
                if (!snapshot.exists()) null
                else snapshot.toObject(
                    UserProfile::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val toLog = firestoreError ?: (error as? Exception)
                if (toLog != null && auth?.currentUser?.uid == userId) {
                    handleFirestoreError(toLog, OperationType.GET, docRef.path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    fun observeSessions(userId: String): Flow<List<SkydiveSession>> = flow {
        val firestore = db
        if (firestore == null || userId.isBlank()) {
            emit(emptyList())
            return@flow
        }
        val path = "users/$userId/sessions"
        firestore.collection("users")
            .document(userId)
            .collection("sessions")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(25)
            .snapshots()
            .map { snapshot ->
                snapshot.toObjects(
                    SkydiveSession::class.java,
                    DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                )
            }
            .catch { error ->
                val firestoreError = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (firestoreError == null && error is CancellationException) throw error
                val toLog = firestoreError ?: (error as? Exception)
                if (toLog != null && auth?.currentUser?.uid == userId) {
                    handleFirestoreError(toLog, OperationType.LIST, path)
                }
                throw error
            }
            .collect { emit(it) }
    }

    suspend fun updatePreferences(
        userId: String,
        autoSpeakReplies: Boolean,
        includeScreenContext: Boolean,
        includeAccessibilityTree: Boolean
    ): Result<Unit> {
        val firestore = db ?: return Result.success(Unit)
        var docPath = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val docRef = firestore.collection("users").document(uid)
            docPath = docRef.path
            docRef.update(
                mapOf(
                    "autoSpeakReplies" to autoSpeakReplies,
                    "includeScreenContext" to includeScreenContext,
                    "includeAccessibilityTree" to includeAccessibilityTree,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun createSession(
        userId: String,
        title: String,
        mode: String
    ): Result<String> {
        val firestore = db ?: return Result.success("")
        var docPath = "users/$userId/sessions"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val safeMode = if (mode in ALLOWED_MODES) mode else SkydiveSession.MODE_COPILOT_CHAT
            val safeTitle = title.trim().take(120).ifBlank { "Skydive Session" }
            val sessionRef = firestore.collection("users")
                .document(uid)
                .collection("sessions")
                .document()
            docPath = sessionRef.path

            val payload = mapOf(
                "userId" to uid,
                "title" to safeTitle,
                "mode" to safeMode,
                "durationSeconds" to 0L,
                "promptCount" to 0L,
                "status" to SkydiveSession.STATUS_ACTIVE,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            sessionRef.set(payload).await()

            firestore.collection("users").document(uid).update(
                mapOf(
                    "totalSessions" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()

            Result.success(sessionRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun updateSessionProgress(
        userId: String,
        sessionId: String,
        summary: String?,
        durationSeconds: Long,
        promptCount: Long,
        completed: Boolean
    ): Result<Unit> {
        val firestore = db ?: return Result.success(Unit)
        if (sessionId.isBlank()) return Result.success(Unit)
        var docPath = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(sessionId.isNotBlank()) { "Session ID must not be blank" }
            val docRef = firestore.collection("users")
                .document(uid)
                .collection("sessions")
                .document(sessionId)
            docPath = docRef.path

            val safeDuration = durationSeconds.coerceIn(0L, 600L)
            val safePrompts = promptCount.coerceIn(0L, 500L)
            val safeStatus = if (completed) {
                SkydiveSession.STATUS_COMPLETED
            } else {
                SkydiveSession.STATUS_ACTIVE
            }

            val updates = mapOf(
                "summary" to summary?.trim()?.take(1000),
                "durationSeconds" to safeDuration,
                "promptCount" to safePrompts,
                "status" to safeStatus,
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }

            docRef.update(updates).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docPath)
            Result.failure(e)
        }
    }

    suspend fun deleteSession(userId: String, sessionId: String): Result<Unit> {
        val firestore = db ?: return Result.success(Unit)
        var docPath = "users/$userId/sessions/$sessionId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(sessionId.isNotBlank()) { "Session ID must not be blank" }
            val docRef = firestore.collection("users")
                .document(uid)
                .collection("sessions")
                .document(sessionId)
            docPath = docRef.path
            docRef.delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, docPath)
            Result.failure(e)
        }
    }

    companion object {
        private val ALLOWED_MODES = setOf(
            SkydiveSession.MODE_SCREEN_AND_VOICE,
            SkydiveSession.MODE_VOICE_ONLY,
            SkydiveSession.MODE_COPILOT_CHAT
        )
    }
}
