package com.solson.core.database

import com.solson.core.model.ChatMessage
import com.solson.core.model.Conversation
import com.solson.core.model.MemoryImportance
import com.solson.core.model.MemoryTopic
import com.solson.core.model.MessageFeedback
import com.solson.core.model.MessageRole
import com.solson.core.model.UserMemoryProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager
import java.sql.Types

/**
 * Pure-JVM SQLite transaction-boundary regression tests for [ChatRepository] and
 * [MemoryRepository] using real JDBC transactions (`autoCommit = false`, `commit`, `rollback`).
 */
class RepositoryTransactionTest {

    private class JdbcTransactionRunner(private val connection: Connection) : DbTransactionRunner {
        private var depth: Int = 0

        override suspend fun <T> runInTransaction(block: suspend () -> T): T {
            if (depth > 0) {
                depth++
                try {
                    return block()
                } finally {
                    depth--
                }
            }
            connection.autoCommit = false
            depth = 1
            return try {
                val result = block()
                connection.commit()
                result
            } catch (t: Throwable) {
                runCatching { connection.rollback() }
                throw t
            } finally {
                depth = 0
                runCatching { connection.autoCommit = true }
            }
        }
    }

    private class SqliteConversationDao(
        private val connection: Connection
    ) : ConversationDao {
        var onBeforeTouch: (() -> Unit)? = null
        var onBeforeDeleteAll: (() -> Unit)? = null

        override fun observeAll(): Flow<List<ConversationEntity>> = emptyFlow()

        override suspend fun getById(id: String): ConversationEntity? =
            connection.prepareStatement("SELECT * FROM conversations WHERE id = ? LIMIT 1").use { ps ->
                ps.setString(1, id)
                ps.executeQuery().use { rs ->
                    if (rs.next()) readConversation(rs) else null
                }
            }

        override suspend fun getMaxSequenceNumber(): Int =
            connection.createStatement().use { st ->
                st.executeQuery("SELECT COALESCE(MAX(sequenceNumber), 0) FROM conversations").use { rs ->
                    if (rs.next()) rs.getInt(1) else 0
                }
            }

        override suspend fun upsert(entity: ConversationEntity) {
            connection.prepareStatement(
                """INSERT OR REPLACE INTO conversations (
                    id, title, sequenceNumber, createdAtMillis, updatedAtMillis,
                    activeModelWireId, parentConversationId, parentMessageId,
                    branchedFromSummary, isTemporary
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"""
            ).use { ps ->
                ps.setString(1, entity.id)
                ps.setString(2, entity.title)
                ps.setInt(3, entity.sequenceNumber)
                ps.setLong(4, entity.createdAtMillis)
                ps.setLong(5, entity.updatedAtMillis)
                setNullableString(ps, 6, entity.activeModelWireId)
                setNullableString(ps, 7, entity.parentConversationId)
                setNullableString(ps, 8, entity.parentMessageId)
                setNullableString(ps, 9, entity.branchedFromSummary)
                ps.setInt(10, if (entity.isTemporary) 1 else 0)
                ps.executeUpdate()
            }
        }

        override suspend fun rename(id: String, title: String, updatedAt: Long) {
            connection.prepareStatement(
                "UPDATE conversations SET title = ?, updatedAtMillis = ? WHERE id = ?"
            ).use { ps ->
                ps.setString(1, title)
                ps.setLong(2, updatedAt)
                ps.setString(3, id)
                ps.executeUpdate()
            }
        }

        override suspend fun touch(id: String, updatedAt: Long, modelWireId: String?) {
            onBeforeTouch?.invoke()
            connection.prepareStatement(
                "UPDATE conversations SET updatedAtMillis = ?, activeModelWireId = ? WHERE id = ?"
            ).use { ps ->
                ps.setLong(1, updatedAt)
                setNullableString(ps, 2, modelWireId)
                ps.setString(3, id)
                ps.executeUpdate()
            }
        }

        override suspend fun deleteById(id: String) {
            connection.prepareStatement("DELETE FROM conversations WHERE id = ?").use { ps ->
                ps.setString(1, id)
                ps.executeUpdate()
            }
        }

        override suspend fun deleteTemporary() {
            connection.createStatement().use { st ->
                st.executeUpdate("DELETE FROM conversations WHERE isTemporary = 1")
            }
        }

        override suspend fun deleteAll() {
            onBeforeDeleteAll?.invoke()
            connection.createStatement().use { st ->
                st.executeUpdate("DELETE FROM conversations")
            }
        }

        override suspend fun getAll(): List<ConversationEntity> =
            connection.createStatement().use { st ->
                st.executeQuery("SELECT * FROM conversations ORDER BY updatedAtMillis DESC").use { rs ->
                    buildList {
                        while (rs.next()) add(readConversation(rs))
                    }
                }
            }

        private fun readConversation(rs: java.sql.ResultSet): ConversationEntity = ConversationEntity(
            id = rs.getString("id"),
            title = rs.getString("title"),
            sequenceNumber = rs.getInt("sequenceNumber"),
            createdAtMillis = rs.getLong("createdAtMillis"),
            updatedAtMillis = rs.getLong("updatedAtMillis"),
            activeModelWireId = rs.getString("activeModelWireId"),
            parentConversationId = rs.getString("parentConversationId"),
            parentMessageId = rs.getString("parentMessageId"),
            branchedFromSummary = rs.getString("branchedFromSummary"),
            isTemporary = rs.getInt("isTemporary") != 0
        )
    }

    private class SqliteMessageDao(
        private val connection: Connection
    ) : MessageDao {
        var onBeforeUpsertAll: ((List<MessageEntity>) -> Unit)? = null

        override fun observeForConversation(conversationId: String): Flow<List<MessageEntity>> = emptyFlow()

        override suspend fun getForConversation(conversationId: String): List<MessageEntity> =
            connection.prepareStatement(
                "SELECT * FROM messages WHERE conversationId = ? ORDER BY createdAtMillis ASC"
            ).use { ps ->
                ps.setString(1, conversationId)
                ps.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) add(readMessage(rs))
                    }
                }
            }

        override suspend fun getAll(): List<MessageEntity> =
            connection.createStatement().use { st ->
                st.executeQuery("SELECT * FROM messages ORDER BY createdAtMillis ASC").use { rs ->
                    buildList {
                        while (rs.next()) add(readMessage(rs))
                    }
                }
            }

        override suspend fun upsert(entity: MessageEntity) {
            insertOne(entity)
        }

        override suspend fun upsertAll(entities: List<MessageEntity>) {
            onBeforeUpsertAll?.invoke(entities)
            entities.forEach { insertOne(it) }
        }

        override suspend fun setFeedback(messageId: String, feedback: Int) {
            connection.prepareStatement("UPDATE messages SET feedback = ? WHERE id = ?").use { ps ->
                ps.setInt(1, feedback)
                ps.setString(2, messageId)
                ps.executeUpdate()
            }
        }

        override suspend fun deleteById(messageId: String) {
            connection.prepareStatement("DELETE FROM messages WHERE id = ?").use { ps ->
                ps.setString(1, messageId)
                ps.executeUpdate()
            }
        }

        override suspend fun deleteFromTimestamp(conversationId: String, fromCreatedAt: Long) {
            connection.prepareStatement(
                "DELETE FROM messages WHERE conversationId = ? AND createdAtMillis >= ?"
            ).use { ps ->
                ps.setString(1, conversationId)
                ps.setLong(2, fromCreatedAt)
                ps.executeUpdate()
            }
        }

        override suspend fun deleteAll() {
            connection.createStatement().use { st ->
                st.executeUpdate("DELETE FROM messages")
            }
        }

        private fun insertOne(entity: MessageEntity) {
            connection.prepareStatement(
                """INSERT OR REPLACE INTO messages (
                    id, conversationId, role, content, reasoningContent,
                    createdAtMillis, modelShortCode, tokensPerSecond, latencyMs,
                    feedback, isError
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"""
            ).use { ps ->
                ps.setString(1, entity.id)
                ps.setString(2, entity.conversationId)
                ps.setString(3, entity.role)
                ps.setString(4, entity.content)
                setNullableString(ps, 5, entity.reasoningContent)
                ps.setLong(6, entity.createdAtMillis)
                setNullableString(ps, 7, entity.modelShortCode)
                if (entity.tokensPerSecond == null) {
                    ps.setNull(8, Types.REAL)
                } else {
                    ps.setDouble(8, entity.tokensPerSecond.toDouble())
                }
                if (entity.latencyMs == null) {
                    ps.setNull(9, Types.INTEGER)
                } else {
                    ps.setLong(9, entity.latencyMs)
                }
                ps.setInt(10, entity.feedback)
                ps.setInt(11, if (entity.isError) 1 else 0)
                ps.executeUpdate()
            }
        }

        private fun readMessage(rs: java.sql.ResultSet): MessageEntity {
            val tpsObj = rs.getObject("tokensPerSecond") as? Number
            val latencyObj = rs.getObject("latencyMs") as? Number
            return MessageEntity(
                id = rs.getString("id"),
                conversationId = rs.getString("conversationId"),
                role = rs.getString("role"),
                content = rs.getString("content"),
                reasoningContent = rs.getString("reasoningContent"),
                createdAtMillis = rs.getLong("createdAtMillis"),
                modelShortCode = rs.getString("modelShortCode"),
                tokensPerSecond = tpsObj?.toFloat(),
                latencyMs = latencyObj?.toLong(),
                feedback = rs.getInt("feedback"),
                isError = rs.getInt("isError") != 0
            )
        }
    }

    private class SqliteMemoryDao(
        private val connection: Connection
    ) : MemoryDao {
        var onBeforeDeleteNote: ((String) -> Unit)? = null
        var onBeforeClearNotes: (() -> Unit)? = null

        override fun observeProfile(): Flow<UserMemoryProfileEntity?> = emptyFlow()

        override suspend fun getProfile(): UserMemoryProfileEntity? =
            connection.createStatement().use { st ->
                st.executeQuery("SELECT * FROM user_memory_profile WHERE id = 1 LIMIT 1").use { rs ->
                    if (rs.next()) {
                        UserMemoryProfileEntity(
                            id = rs.getInt("id"),
                            name = rs.getString("name"),
                            userDescription = rs.getString("userDescription"),
                            interestingTopic = rs.getString("interestingTopic"),
                            generalCharacteristic = rs.getString("generalCharacteristic"),
                            updatedAtMillis = rs.getLong("updatedAtMillis")
                        )
                    } else {
                        null
                    }
                }
            }

        override suspend fun upsertProfile(entity: UserMemoryProfileEntity) {
            connection.prepareStatement(
                """INSERT OR REPLACE INTO user_memory_profile (
                    id, name, userDescription, interestingTopic, generalCharacteristic, updatedAtMillis
                ) VALUES (?, ?, ?, ?, ?, ?)"""
            ).use { ps ->
                ps.setInt(1, entity.id)
                ps.setString(2, entity.name)
                ps.setString(3, entity.userDescription)
                ps.setString(4, entity.interestingTopic)
                ps.setString(5, entity.generalCharacteristic)
                ps.setLong(6, entity.updatedAtMillis)
                ps.executeUpdate()
            }
        }

        override suspend fun clearProfile() {
            connection.createStatement().use { st ->
                st.executeUpdate("DELETE FROM user_memory_profile")
            }
        }

        override fun observeNotes(): Flow<List<MemoryNoteEntity>> = emptyFlow()

        override suspend fun getNotes(): List<MemoryNoteEntity> =
            connection.createStatement().use { st ->
                st.executeQuery("SELECT * FROM memory_notes ORDER BY updatedAtMillis DESC").use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(
                                MemoryNoteEntity(
                                    id = rs.getString("id"),
                                    title = rs.getString("title"),
                                    content = rs.getString("content"),
                                    createdAtMillis = rs.getLong("createdAtMillis"),
                                    updatedAtMillis = rs.getLong("updatedAtMillis"),
                                    topic = rs.getString("topic"),
                                    importance = rs.getString("importance"),
                                    conflictWithNoteId = rs.getString("conflictWithNoteId"),
                                    conflictSummary = rs.getString("conflictSummary"),
                                    autoCaptured = rs.getInt("autoCaptured") != 0
                                )
                            )
                        }
                    }
                }
            }

        override suspend fun upsertNote(entity: MemoryNoteEntity) {
            connection.prepareStatement(
                """INSERT OR REPLACE INTO memory_notes (
                    id, title, content, createdAtMillis, updatedAtMillis,
                    topic, importance, conflictWithNoteId, conflictSummary, autoCaptured
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"""
            ).use { ps ->
                ps.setString(1, entity.id)
                ps.setString(2, entity.title)
                ps.setString(3, entity.content)
                ps.setLong(4, entity.createdAtMillis)
                ps.setLong(5, entity.updatedAtMillis)
                ps.setString(6, entity.topic)
                ps.setString(7, entity.importance)
                setNullableString(ps, 8, entity.conflictWithNoteId)
                setNullableString(ps, 9, entity.conflictSummary)
                ps.setInt(10, if (entity.autoCaptured) 1 else 0)
                ps.executeUpdate()
            }
        }

        override suspend fun deleteNote(noteId: String) {
            onBeforeDeleteNote?.invoke(noteId)
            connection.prepareStatement("DELETE FROM memory_notes WHERE id = ?").use { ps ->
                ps.setString(1, noteId)
                ps.executeUpdate()
            }
        }

        override suspend fun clearNotes() {
            onBeforeClearNotes?.invoke()
            connection.createStatement().use { st ->
                st.executeUpdate("DELETE FROM memory_notes")
            }
        }
    }

    private fun openInMemoryDb(): Connection {
        val conn = DriverManager.getConnection("jdbc:sqlite::memory:")
        conn.createStatement().use { st ->
            st.execute("PRAGMA foreign_keys=ON")
            st.execute(
                """CREATE TABLE conversations (
                    id TEXT NOT NULL PRIMARY KEY,
                    title TEXT NOT NULL,
                    sequenceNumber INTEGER NOT NULL,
                    createdAtMillis INTEGER NOT NULL,
                    updatedAtMillis INTEGER NOT NULL,
                    activeModelWireId TEXT,
                    parentConversationId TEXT,
                    parentMessageId TEXT,
                    branchedFromSummary TEXT,
                    isTemporary INTEGER NOT NULL DEFAULT 0
                )"""
            )
            st.execute(
                """CREATE TABLE messages (
                    id TEXT NOT NULL PRIMARY KEY,
                    conversationId TEXT NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    reasoningContent TEXT,
                    createdAtMillis INTEGER NOT NULL,
                    modelShortCode TEXT,
                    tokensPerSecond REAL,
                    latencyMs INTEGER,
                    feedback INTEGER NOT NULL,
                    isError INTEGER NOT NULL,
                    FOREIGN KEY(conversationId) REFERENCES conversations(id) ON UPDATE NO ACTION ON DELETE CASCADE
                )"""
            )
            st.execute(
                """CREATE TABLE user_memory_profile (
                    id INTEGER NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    userDescription TEXT NOT NULL,
                    interestingTopic TEXT NOT NULL,
                    generalCharacteristic TEXT NOT NULL,
                    updatedAtMillis INTEGER NOT NULL
                )"""
            )
            st.execute(
                """CREATE TABLE memory_notes (
                    id TEXT NOT NULL PRIMARY KEY,
                    title TEXT NOT NULL,
                    content TEXT NOT NULL,
                    createdAtMillis INTEGER NOT NULL,
                    updatedAtMillis INTEGER NOT NULL,
                    topic TEXT NOT NULL DEFAULT 'general',
                    importance TEXT NOT NULL DEFAULT 'medium',
                    conflictWithNoteId TEXT,
                    conflictSummary TEXT,
                    autoCaptured INTEGER NOT NULL DEFAULT 0
                )"""
            )
        }
        return conn
    }

    private suspend fun seedParentConversation(
        chatRepo: ChatRepository
    ): Pair<Conversation, List<ChatMessage>> {
        val parent = chatRepo.createConversation(
            titleFormatter = { seq -> "Parent $seq" },
            activeModelWireId = "n1"
        )
        val m1 = ChatMessage(
            id = "msg-1",
            conversationId = parent.id,
            role = MessageRole.USER,
            content = "Hello",
            createdAtMillis = 1000L
        )
        val m2 = ChatMessage(
            id = "msg-2",
            conversationId = parent.id,
            role = MessageRole.ASSISTANT,
            content = "Hi there",
            createdAtMillis = 2000L,
            tokensPerSecond = 12.5f,
            latencyMs = 150L,
            feedback = MessageFeedback.LIKE
        )
        chatRepo.appendMessage(m1, "n1")
        chatRepo.appendMessage(m2, "n1")
        return parent to listOf(m1, m2)
    }

    @Test
    fun `createBranchedConversation commits branch metadata copied messages and idMap`() = runBlocking {
        openInMemoryDb().use { conn ->
            val repo = ChatRepository(
                SqliteConversationDao(conn),
                SqliteMessageDao(conn),
                JdbcTransactionRunner(conn)
            )
            val (parent, slice) = seedParentConversation(repo)

            val (branch, idMap) = repo.createBranchedConversation(
                parentConversation = parent,
                parentMessageId = slice.last().id,
                messagesToCopy = slice,
                branchedFromSummary = "From greeting",
                branchTitle = "  Branch Alpha  ",
                activeModelWireId = "n2"
            )

            assertEquals("Branch Alpha", branch.title)
            assertEquals(2, branch.sequenceNumber)
            assertEquals(parent.id, branch.parentConversationId)
            assertEquals("msg-2", branch.parentMessageId)
            assertEquals("From greeting", branch.branchedFromSummary)
            assertEquals("n2", branch.activeModelWireId)
            assertEquals(slice.map { it.id }.toSet(), idMap.keys)

            val allConvs = repo.getAllConversations()
            assertEquals(2, allConvs.size)
            val copied = repo.getMessages(branch.id)
            assertEquals(2, copied.size)
            assertEquals(idMap["msg-1"], copied[0].id)
            assertEquals(idMap["msg-2"], copied[1].id)
            assertEquals("Hello", copied[0].content)
            assertEquals("Hi there", copied[1].content)
            assertEquals(MessageFeedback.LIKE, copied[1].feedback)
            assertEquals(2, repo.getMessages(parent.id).size)
        }
    }

    @Test
    fun `createBranchedConversation rolls back conversation and messages on insert failure`() = runBlocking {
        openInMemoryDb().use { conn ->
            val convDao = SqliteConversationDao(conn)
            val msgDao = SqliteMessageDao(conn)
            val repo = ChatRepository(convDao, msgDao, JdbcTransactionRunner(conn))
            val (parent, slice) = seedParentConversation(repo)

            msgDao.onBeforeUpsertAll = { throw IllegalStateException("simulated message insert failure") }
            try {
                repo.createBranchedConversation(
                    parentConversation = parent,
                    parentMessageId = slice.last().id,
                    messagesToCopy = slice,
                    branchedFromSummary = "Should roll back",
                    branchTitle = "Broken Branch",
                    activeModelWireId = null
                )
                fail("Expected IllegalStateException")
            } catch (e: IllegalStateException) {
                assertEquals("simulated message insert failure", e.message)
            }

            assertEquals(1, repo.getAllConversations().size)
            assertEquals(parent.id, repo.getAllConversations().single().id)
            assertEquals(2, repo.getAllMessages().size)
        }
    }

    @Test
    fun `createBranchedConversation propagates CancellationException and rolls back`() = runBlocking {
        openInMemoryDb().use { conn ->
            val convDao = SqliteConversationDao(conn)
            val msgDao = SqliteMessageDao(conn)
            val repo = ChatRepository(convDao, msgDao, JdbcTransactionRunner(conn))
            val (parent, slice) = seedParentConversation(repo)

            msgDao.onBeforeUpsertAll = { throw CancellationException("branch cancelled") }
            try {
                repo.createBranchedConversation(
                    parentConversation = parent,
                    parentMessageId = slice.last().id,
                    messagesToCopy = slice,
                    branchedFromSummary = null,
                    branchTitle = "Cancelled Branch",
                    activeModelWireId = null
                )
                fail("Expected CancellationException")
            } catch (e: CancellationException) {
                assertEquals("branch cancelled", e.message)
            }

            assertEquals(1, repo.getAllConversations().size)
            assertEquals(2, repo.getAllMessages().size)
        }
    }

    @Test
    fun `resolveConflict keepNew true updates existing note clears conflict columns and deletes pending`() = runBlocking {
        openInMemoryDb().use { conn ->
            val repo = MemoryRepository(SqliteMemoryDao(conn), JdbcTransactionRunner(conn))
            repo.upsertNote(
                id = "old-1",
                title = "Old City",
                content = "Lives in Cairo",
                topic = MemoryTopic.FACT,
                importance = MemoryImportance.MEDIUM
            )
            repo.upsertNote(
                id = "pending-1",
                title = "New City",
                content = "Lives in Alexandria",
                topic = MemoryTopic.IDENTITY,
                importance = MemoryImportance.HIGH,
                conflictWithNoteId = "old-1",
                conflictSummary = "City changed",
                autoCaptured = true
            )

            repo.resolveConflict("pending-1", keepNew = true)

            val notes = repo.getNotes()
            assertEquals(1, notes.size)
            val updated = notes.single()
            assertEquals("old-1", updated.id)
            assertEquals("New City", updated.title)
            assertEquals("Lives in Alexandria", updated.content)
            assertEquals(MemoryTopic.IDENTITY, updated.topic)
            assertEquals(MemoryImportance.HIGH, updated.importance)
            assertNull(updated.conflictWithNoteId)
            assertNull(updated.conflictSummary)
            assertFalse(updated.hasConflict)
        }
    }

    @Test
    fun `resolveConflict keepNew true rolls back update when deleting pending note fails`() = runBlocking {
        openInMemoryDb().use { conn ->
            val memoryDao = SqliteMemoryDao(conn)
            val repo = MemoryRepository(memoryDao, JdbcTransactionRunner(conn))
            repo.upsertNote(
                id = "old-1",
                title = "Old City",
                content = "Lives in Cairo",
                topic = MemoryTopic.FACT,
                importance = MemoryImportance.MEDIUM
            )
            repo.upsertNote(
                id = "pending-1",
                title = "New City",
                content = "Lives in Alexandria",
                topic = MemoryTopic.IDENTITY,
                importance = MemoryImportance.HIGH,
                conflictWithNoteId = "old-1",
                conflictSummary = "City changed",
                autoCaptured = true
            )

            memoryDao.onBeforeDeleteNote = { throw IllegalStateException("simulated delete failure") }
            try {
                repo.resolveConflict("pending-1", keepNew = true)
                fail("Expected IllegalStateException")
            } catch (e: IllegalStateException) {
                assertEquals("simulated delete failure", e.message)
            }

            val byId = repo.getNotes().associateBy { it.id }
            assertEquals(2, byId.size)
            assertEquals("Lives in Cairo", byId.getValue("old-1").content)
            assertEquals("Old City", byId.getValue("old-1").title)
            assertEquals(MemoryTopic.FACT, byId.getValue("old-1").topic)
            assertTrue(byId.getValue("pending-1").hasConflict)
            assertEquals("old-1", byId.getValue("pending-1").conflictWithNoteId)
        }
    }

    @Test
    fun `resolveConflict keepNew true propagates CancellationException and rolls back`() = runBlocking {
        openInMemoryDb().use { conn ->
            val memoryDao = SqliteMemoryDao(conn)
            val repo = MemoryRepository(memoryDao, JdbcTransactionRunner(conn))
            repo.upsertNote(
                id = "old-1",
                title = "Old Pref",
                content = "Prefers dark mode",
                topic = MemoryTopic.PREFERENCE,
                importance = MemoryImportance.LOW
            )
            repo.upsertNote(
                id = "pending-1",
                title = "New Pref",
                content = "Prefers light mode",
                topic = MemoryTopic.PREFERENCE,
                importance = MemoryImportance.HIGH,
                conflictWithNoteId = "old-1",
                conflictSummary = "Theme conflict"
            )

            memoryDao.onBeforeDeleteNote = { throw CancellationException("resolve cancelled") }
            try {
                repo.resolveConflict("pending-1", keepNew = true)
                fail("Expected CancellationException")
            } catch (e: CancellationException) {
                assertEquals("resolve cancelled", e.message)
            }

            val byId = repo.getNotes().associateBy { it.id }
            assertEquals(2, byId.size)
            assertEquals("Prefers dark mode", byId.getValue("old-1").content)
            assertNotNull(byId["pending-1"])
        }
    }

    @Test
    fun `resolveConflict keepNew false leaves existing note untouched and deletes pending note`() = runBlocking {
        openInMemoryDb().use { conn ->
            val repo = MemoryRepository(SqliteMemoryDao(conn), JdbcTransactionRunner(conn))
            repo.upsertNote(
                id = "old-1",
                title = "Old Pref",
                content = "Prefers concise replies",
                topic = MemoryTopic.PREFERENCE,
                importance = MemoryImportance.HIGH
            )
            repo.upsertNote(
                id = "pending-1",
                title = "New Pref",
                content = "Prefers verbose replies",
                topic = MemoryTopic.PREFERENCE,
                importance = MemoryImportance.LOW,
                conflictWithNoteId = "old-1",
                conflictSummary = "Verbosity conflict"
            )

            repo.resolveConflict("pending-1", keepNew = false)

            val notes = repo.getNotes()
            assertEquals(1, notes.size)
            assertEquals("old-1", notes.single().id)
            assertEquals("Prefers concise replies", notes.single().content)
            assertFalse(notes.single().hasConflict)
        }
    }

    @Test
    fun `deleteAllConversations rolls back message deletions when conversation delete fails`() = runBlocking {
        openInMemoryDb().use { conn ->
            val convDao = SqliteConversationDao(conn)
            val msgDao = SqliteMessageDao(conn)
            val repo = ChatRepository(convDao, msgDao, JdbcTransactionRunner(conn))
            seedParentConversation(repo)

            convDao.onBeforeDeleteAll = { throw IllegalStateException("simulated conversations wipe failure") }
            try {
                repo.deleteAllConversations()
                fail("Expected IllegalStateException")
            } catch (e: IllegalStateException) {
                assertEquals("simulated conversations wipe failure", e.message)
            }

            assertEquals(1, repo.getAllConversations().size)
            assertEquals(2, repo.getAllMessages().size)
        }
    }

    @Test
    fun `clearAllMemory rolls back profile deletion when notes deletion fails`() = runBlocking {
        openInMemoryDb().use { conn ->
            val memoryDao = SqliteMemoryDao(conn)
            val repo = MemoryRepository(memoryDao, JdbcTransactionRunner(conn))
            repo.saveProfile(UserMemoryProfile(name = "Alex", userDescription = "Engineer"))
            repo.upsertNote(id = "n1", title = "Note", content = "Saved fact")

            memoryDao.onBeforeClearNotes = { throw IllegalStateException("simulated notes clear failure") }
            try {
                repo.clearAllMemory()
                fail("Expected IllegalStateException")
            } catch (e: IllegalStateException) {
                assertEquals("simulated notes clear failure", e.message)
            }

            assertEquals("Alex", repo.getProfile().name)
            assertEquals(1, repo.getNotes().size)
        }
    }

    @Test
    fun `appendMessage rolls back message insert when conversation touch fails`() = runBlocking {
        openInMemoryDb().use { conn ->
            val convDao = SqliteConversationDao(conn)
            val msgDao = SqliteMessageDao(conn)
            val repo = ChatRepository(convDao, msgDao, JdbcTransactionRunner(conn))
            val parent = repo.createConversation(
                titleFormatter = { seq -> "Chat $seq" },
                activeModelWireId = "n1"
            )
            val beforeUpdatedAt = parent.updatedAtMillis

            convDao.onBeforeTouch = { throw IllegalStateException("simulated touch failure") }
            try {
                repo.appendMessage(
                    ChatMessage(
                        id = "msg-fail",
                        conversationId = parent.id,
                        role = MessageRole.USER,
                        content = "Should roll back",
                        createdAtMillis = beforeUpdatedAt + 5000L
                    ),
                    activeModelWireId = "n2"
                )
                fail("Expected IllegalStateException")
            } catch (e: IllegalStateException) {
                assertEquals("simulated touch failure", e.message)
            }

            assertTrue(repo.getMessages(parent.id).isEmpty())
            val persisted = requireNotNull(repo.getConversation(parent.id))
            assertEquals("n1", persisted.activeModelWireId)
            assertEquals(beforeUpdatedAt, persisted.updatedAtMillis)
        }
    }

    private companion object {
        fun setNullableString(ps: java.sql.PreparedStatement, index: Int, value: String?) {
            if (value == null) {
                ps.setNull(index, Types.VARCHAR)
            } else {
                ps.setString(index, value)
            }
        }
    }
}
