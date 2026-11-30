package com.warped.data.local.db

import android.database.MatrixCursor
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.io.File

class Migration19To20StaticTest {

    private fun readMainSource(relative: String): String {
        val candidates = listOf("src/main/java/$relative", "app/src/main/java/$relative")
        return candidates.map(::File).first { it.exists() }.readText()
    }

    @Test
    fun `MIGRATION_7_8 includes is_gated column`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        val sql = mutableListOf<String>()
        every { db.execSQL(capture(sql)) } answers { nothing }

        MIGRATION_7_8.migrate(db)

        assertThat(sql).hasSize(1)
        assertThat(sql.single()).contains("is_gated INTEGER NOT NULL DEFAULT 0")
    }

    @Test
    fun `MIGRATION_19_20 rebuilds download_checkpoints when is_gated is missing and creates indexes`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        val cursor = mockk<android.database.Cursor>(relaxed = true)
        every { cursor.getColumnIndex("name") } returns 1
        every { cursor.moveToNext() } returnsMany listOf(true, false)
        every { cursor.getString(1) } returns "model_id"
        every { db.query("PRAGMA table_info(`download_checkpoints`)") } returns cursor
        val sql = mutableListOf<String>()
        every { db.execSQL(capture(sql)) } answers { nothing }

        MIGRATION_19_20.migrate(db)

        assertThat(sql.any { it.contains("CREATE TABLE IF NOT EXISTS `download_checkpoints_new`") && it.contains("`is_gated` INTEGER NOT NULL DEFAULT 0") }).isTrue()
        assertThat(sql.any { it.contains("SELECT `model_id`, `file_name`, `file_url`, `total_bytes`, `downloaded_bytes`, 0 FROM `download_checkpoints`") }).isTrue()
        assertThat(sql.any { it.contains("ALTER TABLE `download_checkpoints_new` RENAME TO `download_checkpoints`") }).isTrue()
        assertThat(sql.any { it.contains("index_local_models_file_path") }).isTrue()
        assertThat(sql.any { it.contains("index_conversations_updated_at") }).isTrue()
    }

    @Test
    fun `MIGRATION_19_20 preserves existing is_gated values when normalizing DEFAULT 0`() {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        val cursor = mockk<android.database.Cursor>(relaxed = true)
        every { cursor.getColumnIndex("name") } returns 1
        every { cursor.moveToNext() } returnsMany listOf(true, true, false)
        every { cursor.getString(1) } returnsMany listOf("model_id", "is_gated")
        every { db.query("PRAGMA table_info(`download_checkpoints`)") } returns cursor
        val sql = mutableListOf<String>()
        every { db.execSQL(capture(sql)) } answers { nothing }

        MIGRATION_19_20.migrate(db)

        assertThat(sql.any { it.contains("SELECT `model_id`, `file_name`, `file_url`, `total_bytes`, `downloaded_bytes`, `is_gated` FROM `download_checkpoints`") }).isTrue()
    }

    @Test
    fun `DatabaseModule never enables fallbackToDestructiveMigration and wires MIGRATION_19_20`() {
        val src = readMainSource("com/warped/di/DatabaseModule.kt")
        assertThat(src).doesNotContain("fallbackToDestructiveMigration")
        assertThat(src).contains("MIGRATION_19_20")
    }
}
