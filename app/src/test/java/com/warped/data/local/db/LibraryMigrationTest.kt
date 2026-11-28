package com.warped.data.local.db

import androidx.room.Database
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Library RAG: JVM static gate for the v18 to v19 migration.
 *
 * Mirrors the `VoiceMigrationTest` precedent (the on-device
 * `MigrationTest.migrate18To19` is hardware-gated): asserts the FULL delta
 * (library_documents + library_chunks tables, CASCADE FK, document_id
 * index, no existing table touched) by reading the exported Room schemas
 * (18.json frozen baseline, 19.json export), capturing the exact execSQL
 * statements of [MIGRATION_18_19], and cross-checking them against 19.json.
 */
class LibraryMigrationTest {

    private fun readRepoFile(vararg candidates: String): String {
        val fromClasspath = candidates.firstNotNullOfOrNull { name ->
            javaClass.classLoader?.getResource(name)?.readText()
        }
        if (fromClasspath != null) return fromClasspath
        for (name in candidates) {
            val file = File(name)
            if (file.exists()) return file.readText()
        }
        throw AssertionError(
            "None of the candidate repo files exist: ${candidates.toList()} " +
                "(cwd=${File(".").absolutePath})",
        )
    }

    private fun schemaJson(version: Int): String = readRepoFile(
        "schemas/com.warped.data.local.db.AppDatabase/$version.json",
        "app/schemas/com.warped.data.local.db.AppDatabase/$version.json",
        "com.warped.data.local.db.AppDatabase/$version.json",
    )

    private fun mainSource(relative: String): String = readRepoFile(
        "src/main/java/$relative",
        "app/src/main/java/$relative",
    )

    private fun entitiesOf(schemaText: String): Map<String, JsonObject> =
        Json.parseToJsonElement(schemaText).jsonObject
            .getValue("database").jsonObject
            .getValue("entities").jsonArray
            .associate { it.jsonObject.getValue("tableName").jsonPrimitive.content to it.jsonObject }

    private fun schemaVersion(schemaText: String): Int =
        Json.parseToJsonElement(schemaText).jsonObject
            .getValue("database").jsonObject
            .getValue("version").jsonPrimitive.int

    private fun columnNames(entity: JsonObject): Set<String> =
        entity.getValue("fields").jsonArray
            .map { it.jsonObject.getValue("columnName").jsonPrimitive.content }
            .toSet()

    /** Whitespace-insensitive comparison key for DDL. */
    private fun normalize(sql: String): String =
        sql.replace(Regex("\\s+"), " ").replace(" )", ")").replace("( ", "(").trim()

    private fun captureMigrationSql(): List<String> {
        val db = mockk<SupportSQLiteDatabase>(relaxed = true)
        val statements = mutableListOf<String>()
        every { db.execSQL(capture(statements)) } answers { nothing }
        MIGRATION_18_19.migrate(db)
        return statements
    }

    @Test
    fun `schema versions - 18 json is v18 and 19 json is v19`() {
        assertThat(schemaVersion(schemaJson(18))).isEqualTo(18)
        assertThat(schemaVersion(schemaJson(19))).isEqualTo(19)
    }

    @Test
    fun `exact v19 delta - two new library tables, every other entity unchanged`() {
        val v18 = entitiesOf(schemaJson(18))
        val v19 = entitiesOf(schemaJson(19))
        assertThat(v19.keys - v18.keys).containsExactly("library_documents", "library_chunks")
        assertThat(v18.keys - v19.keys).isEmpty()
        for (table in v18.keys) {
            assertWithMessage("entity %s must keep identical columns between v18 and v19", table)
                .that(columnNames(v19.getValue(table)))
                .containsExactlyElementsIn(columnNames(v18.getValue(table)))
        }
        assertThat(columnNames(v19.getValue("library_documents"))).containsExactly(
            "id", "name", "source_uri", "mime_type", "size_bytes", "char_count",
            "chunk_count", "truncated", "created_at", "updated_at",
        )
        assertThat(columnNames(v19.getValue("library_chunks"))).containsExactly(
            "id", "document_id", "ordinal", "start_offset", "text", "terms", "term_count",
        )
        val fk = v19.getValue("library_chunks").getValue("foreignKeys").jsonArray.single().jsonObject
        assertThat(fk.getValue("table").jsonPrimitive.content).isEqualTo("library_documents")
        assertThat(fk.getValue("onDelete").jsonPrimitive.content).isEqualTo("CASCADE")
    }

    @Test
    fun `migration SQL exactness - DDL agrees with exported schema`() {
        assertThat(MIGRATION_18_19.startVersion).isEqualTo(18)
        assertThat(MIGRATION_18_19.endVersion).isEqualTo(19)
        val statements = captureMigrationSql()
        assertWithMessage("MIGRATION_18_19 must execute exactly 3 statements, got: %s", statements)
            .that(statements).hasSize(3)
        val v19 = entitiesOf(schemaJson(19))
        fun expected(table: String) = normalize(
            v19.getValue(table).getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table),
        )
        assertThat(normalize(statements[0])).isEqualTo(expected("library_documents"))
        assertThat(normalize(statements[1])).isEqualTo(expected("library_chunks"))
        val index = v19.getValue("library_chunks").getValue("indices").jsonArray.single().jsonObject
            .getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", "library_chunks")
        assertThat(normalize(statements[2])).isEqualTo(normalize(index))
        // Additive only: nothing dropped or altered.
        statements.forEach { sql ->
            assertThat(sql.uppercase()).doesNotContain("DROP")
            assertThat(sql.uppercase()).doesNotContain("ALTER")
        }
    }

    @Test
    fun `registration - version 19 annotation, single 18-19 migration, wired into database builder`() {
        AppDatabase::class.java.getAnnotation(Database::class.java)?.let { annotation ->
            assertThat(annotation.version).isAtLeast(19)
        }
        val declaredVersion = "version = (\\d+)".toRegex()
            .find(mainSource("com/warped/data/local/db/AppDatabase.kt"))
            ?.groupValues?.getOrNull(1)?.toIntOrNull()
        assertThat(declaredVersion).isNotNull()
        assertThat(declaredVersion!!).isAtLeast(19)
        val occurrences = "Migration(18, 19)".toRegex(RegexOption.LITERAL)
            .findAll(mainSource("com/warped/data/local/db/Migrations.kt")).count()
        assertThat(occurrences).isEqualTo(1)
        val addMigrationsTail = mainSource("com/warped/di/DatabaseModule.kt").substringAfter("addMigrations")
        assertWithMessage("MIGRATION_18_19 must be wired inside the addMigrations call")
            .that(addMigrationsTail.contains("MIGRATION_18_19")).isTrue()
    }
}
