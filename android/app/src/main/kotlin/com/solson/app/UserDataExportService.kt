package com.solson.app

import android.content.Context
import com.solson.core.database.AttachmentRepository
import com.solson.core.database.ChatRepository
import com.solson.core.database.MemoryRepository
import com.solson.core.experience.api.UserDataExportResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only JSON export for user data ownership.
 * Intentionally excludes secrets/API keys and large downloaded model weight files.
 */
class UserDataExportService(
    private val context: Context,
    private val chatRepository: ChatRepository,
    private val memoryRepository: MemoryRepository,
    private val attachmentRepository: AttachmentRepository
) {
    private val prettyJson = Json { prettyPrint = true }

    suspend fun exportToAppStorage(): UserDataExportResult = withContext(Dispatchers.IO) {
        try {
            val conversations = chatRepository.getAllConversations()
            val messages = chatRepository.getAllMessages()
            val profile = memoryRepository.observeProfile().first()
            val notes = memoryRepository.observeNotes().first()
            val attachments = attachmentRepository.getAll()

            val payload = buildJsonObject {
                put("schemaVersion", 3)
                put("appVersion", "1.2.0")
                put("exportedAtMillis", System.currentTimeMillis())
                put("includesSecrets", false)
                put("includesModelWeights", false)

                put("memoryProfile", buildJsonObject {
                    put("name", profile.name)
                    put("userDescription", profile.userDescription)
                    put("interestingTopic", profile.interestingTopic)
                    put("generalCharacteristic", profile.generalCharacteristic)
                })

                put("memoryNotes", buildJsonArray {
                    notes.forEach { n ->
                        add(buildJsonObject {
                            put("id", n.id)
                            put("title", n.title)
                            put("content", n.content)
                            put("topic", n.topic.wireValue)
                            put("importance", n.importance.wireValue)
                            put("autoCaptured", n.autoCaptured)
                            put("conflictWithNoteId", n.conflictWithNoteId)
                            put("conflictSummary", n.conflictSummary)
                            put("updatedAtMillis", n.updatedAtMillis)
                        })
                    }
                })

                put("conversations", buildJsonArray {
                    conversations.forEach { c ->
                        add(buildJsonObject {
                            put("id", c.id)
                            put("title", c.title)
                            put("createdAtMillis", c.createdAtMillis)
                            put("updatedAtMillis", c.updatedAtMillis)
                            put("activeModelWireId", c.activeModelWireId)
                            put("parentConversationId", c.parentConversationId)
                            put("parentMessageId", c.parentMessageId)
                            put("branchedFromSummary", c.branchedFromSummary)
                            put("isTemporary", c.isTemporary)
                        })
                    }
                })

                put("messages", buildJsonArray {
                    messages.forEach { m ->
                        add(buildJsonObject {
                            put("id", m.id)
                            put("conversationId", m.conversationId)
                            put("role", m.role.name)
                            put("content", m.content)
                            put("reasoningContent", m.reasoningContent)
                            put("modelShortCode", m.modelShortCode)
                            put("createdAtMillis", m.createdAtMillis)
                            put("feedback", m.feedback.name)
                            put("isError", m.isError)
                            put("tokensPerSecond", m.tokensPerSecond)
                        })
                    }
                })

                put("attachments", buildJsonArray {
                    attachments.forEach { a ->
                        add(buildJsonObject {
                            put("id", a.id)
                            put("conversationId", a.conversationId)
                            put("messageId", a.messageId)
                            put("displayName", a.displayName)
                            put("mimeType", a.mimeType)
                            put("kind", a.kind.wireValue)
                            put("sizeBytes", a.sizeBytes)
                            put("widthPx", a.widthPx)
                            put("heightPx", a.heightPx)
                            put("durationMs", a.durationMs)
                            put("sha256", a.sha256)
                            put("ocrText", a.ocrText)
                            put("visualSummary", a.visualSummary)
                            put("createdAtMillis", a.createdAtMillis)
                        })
                    }
                })
            }

            val exportsDir = File(context.filesDir, "exports").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
            val target = File(exportsDir, "solson-export-$stamp.json")
            val text = prettyJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), payload)
            target.writeText(text, Charsets.UTF_8)

            UserDataExportResult(
                success = true,
                filePath = target.absolutePath,
                bytesWritten = target.length()
            )
        } catch (t: Throwable) {
            UserDataExportResult(
                success = false,
                error = t.message ?: "Failed to export local JSON"
            )
        }
    }
}
