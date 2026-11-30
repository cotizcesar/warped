package com.warped.data.local.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    // migrate11To12 removed: schemas < 13 were never exported to app/schemas,
    // so MigrationTestHelper cannot build a v11 database to validate from.

    // Phase 53 (TOGGLE-03 exit gate): v14 -> v15 carries web_override + grounded_sources.
    // Requires a device/emulator; assembleDebug must run first so 15.json exists.
    @Test
    fun migrate14To15_preservesRowsDefaultsOverrideNullAndCascadesSources() {
        val dbName = "migration-test-14-15.db"
        // Seed at v14: one conversation with a user + assistant message.
        helper.createDatabase(dbName, 14).apply {
            execSQL(
                "INSERT INTO conversations(id, title, created_at, updated_at, provider_type, endpoint_id, model_id, system_prompt) " +
                    "VALUES (1, 'grounding chat', 1700000000000, 1700000001000, 'remote', 0, 'm', null)"
            )
            execSQL(
                "INSERT INTO messages(id, conversation_id, role, content, token_count, created_at, images, stats, reasoning) " +
                    "VALUES (10, 1, 'user', 'https://example.com/a', 5, 1700000000000, null, null, null)"
            )
            execSQL(
                "INSERT INTO messages(id, conversation_id, role, content, token_count, created_at, images, stats, reasoning) " +
                    "VALUES (11, 1, 'ASSISTANT', 'reply', 7, 1700000000001, null, null, null)"
            )
            close()
        }

        helper.runMigrationsAndValidate(dbName, 15, true, MIGRATION_14_15).use { db ->
            // Pre-existing rows survive.
            db.query("SELECT COUNT(*) FROM conversations").use { cur ->
                cur.moveToFirst()
                assertEquals("Conversation must survive migration", 1, cur.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM messages WHERE conversation_id = 1").use { cur ->
                cur.moveToFirst()
                assertEquals("Both messages must survive migration", 2, cur.getInt(0))
            }
            // Old rows read web_override NULL (= inherit global default-ON).
            db.query("SELECT web_override FROM conversations WHERE id = 1").use { cur ->
                cur.moveToFirst()
                assertTrue("web_override must default NULL on old rows", cur.isNull(0))
            }
            // grounded_sources starts empty.
            db.query("SELECT COUNT(*) FROM grounded_sources").use { cur ->
                cur.moveToFirst()
                assertEquals("grounded_sources must start empty", 0, cur.getInt(0))
            }

            // Insert ok + omitida rows out of order; read-back must follow source_index.
            db.execSQL(
                "INSERT INTO grounded_sources(message_id, source_index, resolved_url, extracted_text, status) " +
                    "VALUES (11, 1, 'https://example.com/skipped', null, 'omitida')"
            )
            db.execSQL(
                "INSERT INTO grounded_sources(message_id, source_index, resolved_url, extracted_text, status) " +
                    "VALUES (11, 0, 'https://example.com/kept', 'page text', 'ok')"
            )
            db.query(
                "SELECT source_index, resolved_url, extracted_text, status FROM grounded_sources " +
                    "WHERE message_id = 11 ORDER BY source_index ASC"
            ).use { cur ->
                cur.moveToFirst()
                assertEquals(0, cur.getInt(0))
                assertEquals("https://example.com/kept", cur.getString(1))
                assertEquals("page text", cur.getString(2))
                assertEquals("ok", cur.getString(3))
                cur.moveToNext()
                assertEquals(1, cur.getInt(0))
                assertEquals("https://example.com/skipped", cur.getString(1))
                assertTrue(cur.isNull(2))
                assertEquals("omitida", cur.getString(3))
            }

            // Boolean? override round-trips null/0/1.
            db.execSQL("UPDATE conversations SET web_override = 1, updated_at = 2 WHERE id = 1")
            db.query("SELECT web_override FROM conversations WHERE id = 1").use { cur ->
                cur.moveToFirst()
                assertEquals(1, cur.getInt(0))
            }
            db.execSQL("UPDATE conversations SET web_override = 0, updated_at = 3 WHERE id = 1")
            db.query("SELECT web_override FROM conversations WHERE id = 1").use { cur ->
                cur.moveToFirst()
                assertEquals(0, cur.getInt(0))
            }
            db.execSQL("UPDATE conversations SET web_override = NULL, updated_at = 4 WHERE id = 1")
            db.query("SELECT web_override FROM conversations WHERE id = 1").use { cur ->
                cur.moveToFirst()
                assertTrue(cur.isNull(0))
            }

            // Deleting the conversation cascades messages into sources transitively.
            // Room enables FK enforcement in onOpen; the helper's raw connection does not.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM conversations WHERE id = 1")
            db.query("SELECT COUNT(*) FROM messages").use { cur ->
                cur.moveToFirst()
                assertEquals("Messages must cascade with conversation", 0, cur.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM grounded_sources").use { cur ->
                cur.moveToFirst()
                assertEquals("Sources must cascade transitively", 0, cur.getInt(0))
            }
        }
    }

    // Library RAG: v18 -> v19 adds library_documents + library_chunks (CASCADE).
    // Requires a device/emulator; the JVM static gate is LibraryMigrationTest.
    @Test
    fun migrate18To19_preservesChatsAndCreatesLibraryTables() {
        val dbName = "migration-test-18-19.db"
        helper.createDatabase(dbName, 18).apply {
            execSQL(
                "INSERT INTO conversations(id, title, created_at, updated_at, provider_type, endpoint_id, model_id, system_prompt) " +
                    "VALUES (1, 'library chat', 1700000000000, 1700000001000, 'local', 0, 'm', null)"
            )
            execSQL(
                // v18 columns without a schema default (added by earlier migrations) need values here.
                "INSERT INTO messages(id, conversation_id, role, content, token_count, created_at, images, stats, reasoning, audio_duration_ms) " +
                    "VALUES (10, 1, 'user', 'hola', 1, 1700000000000, null, null, null, 0)"
            )
            close()
        }

        helper.runMigrationsAndValidate(dbName, 19, true, MIGRATION_18_19).use { db ->
            db.query("SELECT COUNT(*) FROM messages WHERE conversation_id = 1").use { cur ->
                cur.moveToFirst()
                assertEquals("Messages must survive migration", 1, cur.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM library_documents").use { cur ->
                cur.moveToFirst()
                assertEquals("library_documents must start empty", 0, cur.getInt(0))
            }
            db.execSQL(
                "INSERT INTO library_documents(id, name, source_uri, mime_type, size_bytes, char_count, chunk_count, truncated, created_at, updated_at) " +
                    "VALUES (5, 'notas.md', null, 'text/markdown', 120, 100, 2, 0, 1, 1)"
            )
            db.execSQL(
                "INSERT INTO library_chunks(document_id, ordinal, start_offset, text, terms, term_count) " +
                    "VALUES (5, 0, 0, 'Canción uno', ' cancion uno ', 2), (5, 1, 6, 'uno dos', ' uno dos ', 2)"
            )
            db.query("SELECT text FROM library_chunks WHERE terms LIKE '% cancion %'").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Canción uno", cur.getString(0))
            }
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM library_documents WHERE id = 5")
            db.query("SELECT COUNT(*) FROM library_chunks").use { cur ->
                cur.moveToFirst()
                assertEquals("Chunks must cascade with their document", 0, cur.getInt(0))
            }
        }
    }

    @Test
    fun migrate19To20_deduplicatesLocalModelsAndNormalizesCheckpoints() {
        val dbName = "migration-test-19-20.db"
        helper.createDatabase(dbName, 19).apply {
            execSQL(
                "INSERT INTO download_checkpoints(model_id, file_name, file_url, total_bytes, downloaded_bytes, is_gated) " +
                    "VALUES ('m1', 'a.litertlm', 'https://example.com/a.litertlm', 1000, 500, 1)"
            )
            execSQL(
                "INSERT INTO local_models(id, name, file_path, size_bytes, quantization, parameter_count, architecture, imported_at, model_format) " +
                    "VALUES (1, 'old', '/models/dup.litertlm', 10, 'Q4', '1B', 'LiteRT-LM', 100, 'LITERTLM'), " +
                    "(2, 'new', '/models/dup.litertlm', 10, 'Q4', '1B', 'LiteRT-LM', 200, 'LITERTLM')"
            )
            close()
        }

        helper.runMigrationsAndValidate(dbName, 20, true, MIGRATION_19_20).use { db ->
            db.query("SELECT is_gated FROM download_checkpoints WHERE model_id = 'm1'").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Existing is_gated value must survive rebuild", 1, cur.getInt(0))
            }
            db.query("SELECT id, name FROM local_models WHERE file_path = '/models/dup.litertlm'").use { cur ->
                assertTrue(cur.moveToFirst())
                assertEquals("Latest duplicate row must be kept", 2, cur.getInt(0))
                assertEquals("new", cur.getString(1))
                assertEquals("Duplicate rows must be collapsed", 1, cur.count)
            }
        }
    }
}
