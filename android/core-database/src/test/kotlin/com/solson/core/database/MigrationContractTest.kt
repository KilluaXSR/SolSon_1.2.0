package com.solson.core.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.DriverManager

/** JVM SQLite contract tests for the actual migration SQL. Room annotations
 * have binary retention and cannot be inspected with runtime reflection. */
class MigrationContractTest {
    @Test
    fun `migration 1 to 2 creates expected table and foreign key`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { st ->
                st.execute("PRAGMA foreign_keys=ON")
                st.execute("CREATE TABLE messages (id TEXT NOT NULL PRIMARY KEY)")
                st.execute(SolSonDatabase.MIGRATION_1_2_SQL_TABLE)
                val columns = mutableMapOf<String, Triple<String, Int, Int>>()
                st.executeQuery("PRAGMA table_info(message_attachments)").use { rs ->
                    while (rs.next()) columns[rs.getString("name")] =
                        Triple(rs.getString("type"), rs.getInt("notnull"), rs.getInt("pk"))
                }
                val requiredText = listOf("id", "conversationId", "messageId", "localPath", "displayName", "mimeType", "kind")
                val optionalText = listOf("thumbnailPath", "sourceUriString", "sha256", "ocrText", "visualSummary")
                val integers = listOf("sizeBytes", "widthPx", "heightPx", "durationMs", "createdAtMillis")
                assertEquals((requiredText + optionalText + integers).toSet(), columns.keys)
                requiredText.forEach { assertEquals(Triple("TEXT", 1, if (it == "id") 1 else 0), columns[it]) }
                optionalText.forEach { assertEquals(Triple("TEXT", 0, 0), columns[it]) }
                integers.forEach { assertEquals(Triple("INTEGER", 1, 0), columns[it]) }
                st.executeQuery("PRAGMA foreign_key_list(message_attachments)").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("messages", rs.getString("table"))
                    assertEquals("messageId", rs.getString("from"))
                    assertEquals("id", rs.getString("to"))
                    assertEquals("CASCADE", rs.getString("on_delete"))
                    assertEquals("NO ACTION", rs.getString("on_update"))
                    assertFalse(rs.next())
                }
            }
        }
    }

    @Test
    fun `migration 1 to 2 creates expected indices`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { st ->
                st.execute("CREATE TABLE messages (id TEXT NOT NULL PRIMARY KEY)")
                st.execute(SolSonDatabase.MIGRATION_1_2_SQL_TABLE)
                st.execute(SolSonDatabase.MIGRATION_1_2_SQL_INDEX_MSG)
                st.execute(SolSonDatabase.MIGRATION_1_2_SQL_INDEX_CONV)
                fun columns(index: String): List<String> {
                    val result = mutableListOf<String>()
                    st.executeQuery("PRAGMA index_info($index)").use { rs ->
                        while (rs.next()) result.add(rs.getString("name"))
                    }
                    return result
                }
                assertEquals(listOf("messageId"), columns("index_message_attachments_messageId"))
                assertEquals(listOf("conversationId", "createdAtMillis"), columns("index_message_attachments_conversationId_createdAtMillis"))
            }
        }
    }

    @Test
    fun `migration 1 to 2 metadata targets schema version 1 to 2`() {
        assertEquals(1, SolSonDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, SolSonDatabase.MIGRATION_1_2.endVersion)
        assertFalse(SolSonDatabase.MIGRATION_1_2_SQL_TABLE.contains("DROP TABLE", ignoreCase = true))
    }

    @Test
    fun `migration 2 to 3 preserves existing data and adds branching and smart memory columns`() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { st ->
                st.execute(
                    """CREATE TABLE conversations (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        createdAtMillis INTEGER NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )"""
                )
                st.execute(
                    """CREATE TABLE memory_notes (
                        id TEXT NOT NULL PRIMARY KEY,
                        title TEXT NOT NULL,
                        content TEXT NOT NULL,
                        updatedAtMillis INTEGER NOT NULL
                    )"""
                )
                st.execute("INSERT INTO conversations VALUES ('c1', 'Saved Chat', 1000, 2000)")
                st.execute("INSERT INTO memory_notes VALUES ('n1', 'Pref', 'Concise answers', 3000)")

                SolSonDatabase.MIGRATION_2_3_STATEMENTS.forEach { sql -> st.execute(sql) }

                val convCols = mutableMapOf<String, Triple<String, Int, String?>>()
                st.executeQuery("PRAGMA table_info(conversations)").use { rs ->
                    while (rs.next()) {
                        convCols[rs.getString("name")] =
                            Triple(rs.getString("type"), rs.getInt("notnull"), rs.getString("dflt_value"))
                    }
                }
                assertEquals(Triple("TEXT", 0, null), convCols["parentConversationId"])
                assertEquals(Triple("TEXT", 0, null), convCols["parentMessageId"])
                assertEquals(Triple("TEXT", 0, null), convCols["branchedFromSummary"])
                assertEquals(Triple("INTEGER", 1, "0"), convCols["isTemporary"])

                val noteCols = mutableMapOf<String, Triple<String, Int, String?>>()
                st.executeQuery("PRAGMA table_info(memory_notes)").use { rs ->
                    while (rs.next()) {
                        noteCols[rs.getString("name")] =
                            Triple(rs.getString("type"), rs.getInt("notnull"), rs.getString("dflt_value"))
                    }
                }
                assertEquals(Triple("TEXT", 1, "'general'"), noteCols["topic"])
                assertEquals(Triple("TEXT", 1, "'medium'"), noteCols["importance"])
                assertEquals(Triple("TEXT", 0, null), noteCols["conflictWithNoteId"])
                assertEquals(Triple("TEXT", 0, null), noteCols["conflictSummary"])
                assertEquals(Triple("INTEGER", 1, "0"), noteCols["autoCaptured"])

                st.executeQuery("SELECT title, isTemporary, parentConversationId FROM conversations WHERE id='c1'").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("Saved Chat", rs.getString("title"))
                    assertEquals(0, rs.getInt("isTemporary"))
                    assertEquals(null, rs.getString("parentConversationId"))
                }
                st.executeQuery("SELECT content, topic, importance, autoCaptured FROM memory_notes WHERE id='n1'").use { rs ->
                    assertTrue(rs.next())
                    assertEquals("Concise answers", rs.getString("content"))
                    assertEquals("general", rs.getString("topic"))
                    assertEquals("medium", rs.getString("importance"))
                    assertEquals(0, rs.getInt("autoCaptured"))
                }
            }
        }
    }

    @Test
    fun `migration 2 to 3 metadata is non-destructive and targets schema 2 to 3`() {
        assertEquals(2, SolSonDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, SolSonDatabase.MIGRATION_2_3.endVersion)
        assertEquals(9, SolSonDatabase.MIGRATION_2_3_STATEMENTS.size)
        SolSonDatabase.MIGRATION_2_3_STATEMENTS.forEach { sql ->
            assertTrue(sql.startsWith("ALTER TABLE "))
            assertFalse(sql.contains("DROP TABLE", ignoreCase = true))
            assertFalse(sql.contains("DELETE FROM", ignoreCase = true))
        }
    }
}

