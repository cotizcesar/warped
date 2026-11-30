package com.warped.di

import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import com.warped.data.local.db.AppDatabase
import com.warped.data.local.db.MIGRATION_4_5
import com.warped.data.local.db.MIGRATION_5_6
import com.warped.data.local.db.MIGRATION_6_7
import com.warped.data.local.db.MIGRATION_7_8
import com.warped.data.local.db.MIGRATION_8_9
import com.warped.data.local.db.MIGRATION_9_10
import com.warped.data.local.db.MIGRATION_10_11
import com.warped.data.local.db.MIGRATION_11_12
import com.warped.data.local.db.MIGRATION_12_13
import com.warped.data.local.db.MIGRATION_13_14
import com.warped.data.local.db.MIGRATION_14_15
import com.warped.data.local.db.MIGRATION_15_16
import com.warped.data.local.db.MIGRATION_16_17
import com.warped.data.local.db.MIGRATION_17_18
import com.warped.data.local.db.MIGRATION_18_19
import com.warped.data.local.db.MIGRATION_19_20
import com.warped.data.local.db.MIGRATION_20_21
import com.warped.data.local.db.dao.BenchmarkResultDao
import com.warped.data.local.db.dao.ConversationDao
import com.warped.data.local.db.dao.DownloadCheckpointDao
import com.warped.data.local.db.dao.GroundedSourceDao
import com.warped.data.local.db.dao.LibraryDao
import com.warped.data.local.db.dao.LocalModelDao
import com.warped.data.local.db.dao.McpServerDao
import com.warped.data.local.db.dao.MessageDao
import com.warped.data.local.db.dao.PresetDao
import com.warped.data.local.db.dao.RemoteEndpointDao
import com.warped.data.local.db.dao.UserMemoryDao
import com.warped.data.local.security.KeystoreManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.security.SecureRandom
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    private const val DB_PASSPHRASE_KEY = "db_passphrase"

    @Provides
    @Singleton
    fun provideDatabase(
        @ApplicationContext context: Context,
        keystoreManager: KeystoreManager
    ): AppDatabase {
        // Phase 59 (16KB): sqlcipher-android 4.19.1 does NOT auto-load its
        // native lib — the legacy android-database-sqlcipher 4.5.4 did
        // (SQLiteDatabase$1 static init). Without this, the first DB open
        // crashes with UnsatisfiedLinkError in nativeOpen. Idempotent.
        System.loadLibrary("sqlcipher")
        val passphrase = getOrCreateDbPassphrase(context, keystoreManager)
        val factory = SupportOpenHelperFactory(resolveDbKey(context, keystoreManager, passphrase))
        return Room.databaseBuilder(context, AppDatabase::class.java, "warped.db")
            .openHelperFactory(factory)
            .addMigrations(
                MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12,
                MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16,
                MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20,
                MIGRATION_20_21,
            )
            .build()
    }

    private const val DB_RAW_KEY_FLAG = "db_raw_key_v1"

    /**
     * Startup cost: a text passphrase makes SQLCipher run PBKDF2 (256k
     * iterations) on EVERY open — ~0.5–1.5 s on slow 2 GB phones. The stored
     * secret is already 32 random bytes (64 hex chars), so it is used as a
     * RAW key (`x'…'`), which skips key derivation with the same entropy.
     * Existing databases are re-keyed once (WAL checkpointed, file backed up,
     * restored on any failure — never data loss; falls back to the old key).
     */
    private fun resolveDbKey(context: Context, keystoreManager: KeystoreManager, passphrase: ByteArray): ByteArray {
        val hex = String(passphrase, Charsets.UTF_8)
        if (!hex.matches(Regex("[0-9a-f]{64}"))) return passphrase
        val rawKey = "x'$hex'".toByteArray(Charsets.UTF_8)
        if (keystoreManager.getOrThrow(DB_RAW_KEY_FLAG) == "1") return rawKey
        val dbFile = context.getDatabasePath("warped.db")
        if (!dbFile.exists()) {
            keystoreManager.putBlocking(DB_RAW_KEY_FLAG, "1")
            return rawKey
        }
        val backup = java.io.File(dbFile.parentFile, "warped.db.rekey-backup")
        var backupCreated = false
        return try {
            if (backup.exists()) backup.delete()
            net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
                dbFile.path, passphrase, null,
                net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READWRITE, null, null
            ).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
                dbFile.copyTo(backup, overwrite = true)
                backupCreated = true
                // PRAGMA rekey returns a row: rawQuery, not execSQL.
                db.rawQuery("PRAGMA rekey = \"x'$hex'\"", null).use { it.moveToFirst() }
            }
            keystoreManager.putBlocking(DB_RAW_KEY_FLAG, "1")
            backup.delete()
            timber.log.Timber.i("DatabaseModule: re-keyed database to raw key")
            rawKey
        } catch (e: Exception) {
            if (!backupCreated && canOpenWithKey(dbFile.path, rawKey)) {
                runCatching { keystoreManager.putBlocking(DB_RAW_KEY_FLAG, "1") }
                timber.log.Timber.i("DatabaseModule: recovered already-rekeyed database")
                return rawKey
            }
            timber.log.Timber.e(e, "DatabaseModule: raw-key migration failed — keeping passphrase")
            if (backupCreated && backup.exists()) {
                runCatching { backup.copyTo(dbFile, overwrite = true); backup.delete() }
            }
            passphrase
        }
    }

    private fun canOpenWithKey(dbPath: String, key: ByteArray): Boolean = runCatching {
        net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
            dbPath, key, null,
            net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READONLY, null, null
        ).use { db ->
            db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
        }
        true
    }.getOrDefault(false)

    private fun getOrCreateDbPassphrase(context: Context, keystoreManager: KeystoreManager): ByteArray {
        val existing = keystoreManager.getOrThrow(DB_PASSPHRASE_KEY)
        if (existing != null) {
            return existing.toByteArray(Charsets.UTF_8)
        }
        val dbFile = context.getDatabasePath("warped.db")
        check(!dbFile.exists()) {
            "Encrypted database exists on disk but Keystore passphrase is missing; refusing to overwrite"
        }
        val newPhrase = generatePassphrase()
        keystoreManager.putBlocking(DB_PASSPHRASE_KEY, newPhrase)
        return newPhrase.toByteArray(Charsets.UTF_8)
    }

    private fun generatePassphrase(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    @Provides
    fun provideConversationDao(db: AppDatabase): ConversationDao = db.conversationDao()

    @Provides
    fun provideMessageDao(db: AppDatabase): MessageDao = db.messageDao()

    @Provides
    fun provideRemoteEndpointDao(db: AppDatabase): RemoteEndpointDao = db.remoteEndpointDao()

    @Provides
    fun provideLocalModelDao(db: AppDatabase): LocalModelDao = db.localModelDao()

    @Provides
    fun providePresetDao(db: AppDatabase): PresetDao = db.presetDao()

    @Provides
    fun provideDownloadCheckpointDao(db: AppDatabase): DownloadCheckpointDao = db.downloadCheckpointDao()

    @Provides
    fun provideBenchmarkResultDao(db: AppDatabase): BenchmarkResultDao = db.benchmarkResultDao()

    @Provides
    fun provideGroundedSourceDao(db: AppDatabase): GroundedSourceDao = db.groundedSourceDao()

    @Provides
    fun provideLibraryDao(db: AppDatabase): LibraryDao = db.libraryDao()

    @Provides
    fun provideUserMemoryDao(db: AppDatabase): UserMemoryDao = db.userMemoryDao()

    @Provides
    fun provideMcpServerDao(db: AppDatabase): McpServerDao = db.mcpServerDao()

    @Provides
    @Singleton
    fun provideWorkManager(@ApplicationContext context: Context): WorkManager =
        WorkManager.getInstance(context)
}
