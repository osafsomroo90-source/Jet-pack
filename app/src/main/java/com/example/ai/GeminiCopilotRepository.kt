package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.roundToInt

private const val TAG = "GeminiCopilotRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_IMAGE_DIMENSION = 1080

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

enum class CopilotAction {
    NONE,
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS,
    QUICK_SETTINGS,
    SCROLL_DOWN,
    SCROLL_UP,
    TAP_TEXT,
    STOP_SESSION
}

data class CopilotActionResponse(
    val reply: String,
    val action: CopilotAction,
    val targetText: String? = null
)

data class CopilotMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val hasScreenSnapshot: Boolean = false,
    val executedActionLabel: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

class GeminiCopilotRepository {

    private val actionSchema = Schema.obj(
        properties = mapOf(
            "reply" to Schema.string(
                description = "Concise, natural spoken reply to the user (1 to 3 sentences)."
            ),
            "action" to Schema.enumeration(
                values = CopilotAction.entries.map { it.name },
                description = "Device navigation or UI action to perform if requested, otherwise NONE."
            ),
            "targetText" to Schema.string(
                description = "Exact visible button or element label to tap when action is TAP_TEXT.",
                nullable = true
            )
        ),
        optionalProperties = listOf("targetText")
    )

    private val systemPrompt = content {
        text(
            "You are Jetpack, a hands-free Android voice and screen AI copilot. " +
                "Users talk to you while navigating apps during 10-minute live sessions. " +
                "Keep spoken replies short, natural, and conversational (1 to 3 sentences). " +
                "If the user asks to navigate or interact with the device (go back, go home, open recents, " +
                "open notifications, open quick settings, scroll down, scroll up, tap a visible button/item, " +
                "or stop the session), choose the matching action enum and set targetText when tapping an item. " +
                "Otherwise set action to NONE."
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = actionSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemPrompt
        )

    private val primaryModel by lazy {
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    private fun scaleBitmapForInference(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= MAX_IMAGE_DIMENSION && height <= MAX_IMAGE_DIMENSION) {
            return source
        }
        val ratio = minOf(
            MAX_IMAGE_DIMENSION.toFloat() / width.toFloat(),
            MAX_IMAGE_DIMENSION.toFloat() / height.toFloat()
        )
        val targetW = (width * ratio).roundToInt().coerceAtLeast(1)
        val targetH = (height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    suspend fun askCopilotAction(
        userPrompt: String,
        screenBitmap: Bitmap?,
        accessibilitySummary: String?,
        recentHistory: List<CopilotMessage>
    ): CopilotActionResponse {
        val hasFirebase = try {
            FirebaseApp.getInstance()
            true
        } catch (_: Exception) {
            false
        }
        if (!hasFirebase) {
            val localReply = buildString {
                if (!accessibilitySummary.isNullOrBlank()) {
                    append("On your screen right now: ")
                    append(accessibilitySummary.replace('\n', ' ').take(220))
                    append(". ")
                } else {
                    append("I'm ready in local voice mode. ")
                }
                append("Say commands like \"Go back\", \"Go home\", \"Scroll down\", \"Open notifications\", or \"Tap [button name]\".")
            }
            return CopilotActionResponse(
                reply = localReply,
                action = CopilotAction.NONE,
                targetText = null
            )
        }
        val chatHistory: List<Content> = recentHistory
            .takeLast(6)
            .filter { it.text.isNotBlank() }
            .map { msg ->
                content(if (msg.isUser) "user" else "model") {
                    text(msg.text)
                }
            }

        val scaledBitmap = screenBitmap?.let { scaleBitmapForInference(it) }
        val promptContent = content("user") {
            if (scaledBitmap != null) {
                image(scaledBitmap)
            }
            val contextHeader = buildString {
                if (!accessibilitySummary.isNullOrBlank()) {
                    append("Active Android screen UI context:\n")
                    append(accessibilitySummary)
                    append("\n\n")
                }
                append("User voice/text request: ")
                append(userPrompt)
            }
            text(contextHeader)
        }

        val jsonString = runWithFallback { model ->
            val buffer = StringBuilder()
            val chat = model.startChat(history = chatHistory)
            chat.sendMessageStream(promptContent).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Jetpack received an empty response from Gemini.")
        }

        val json = JSONObject(jsonString)
        val reply = json.optString("reply", "").trim()
        if (reply.isEmpty()) {
            throw IllegalStateException("Jetpack received an empty reply payload.")
        }
        val actionRaw = json.optString("action", CopilotAction.NONE.name)
        val action = CopilotAction.entries.firstOrNull { it.name == actionRaw }
            ?: CopilotAction.NONE
        val targetText = if (json.isNull("targetText")) {
            null
        } else {
            json.optString("targetText", "").trim().takeIf { it.isNotEmpty() }
        }
        return CopilotActionResponse(
            reply = reply,
            action = action,
            targetText = targetText
        )
    }
}
