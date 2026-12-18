package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    val userId: String = "",
    val displayName: String = "Pilot",
    val autoSpeakReplies: Boolean = true,
    val includeScreenContext: Boolean = true,
    val includeAccessibilityTree: Boolean = true,
    val totalSessions: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class SkydiveSession(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val summary: String = "",
    val mode: String = MODE_SCREEN_AND_VOICE,
    val durationSeconds: Long = 0L,
    val promptCount: Long = 0L,
    val status: String = STATUS_ACTIVE,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    companion object {
        const val MODE_SCREEN_AND_VOICE = "SCREEN_AND_VOICE"
        const val MODE_VOICE_ONLY = "VOICE_ONLY"
        const val MODE_COPILOT_CHAT = "COPILOT_CHAT"

        const val STATUS_ACTIVE = "ACTIVE"
        const val STATUS_COMPLETED = "COMPLETED"
    }
}
