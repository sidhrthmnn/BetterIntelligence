package com.betterintelligence.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ModelEntity::class,
        IpcLogEntity::class,
        ClientAppPolicyEntity::class,
        ChatMessageEntity::class,
        MemorySnippetEntity::class,
        MemoryGrantEntity::class,
        HardwarePerformanceLogEntity::class,
        ConversationEntity::class
    ],
    version = 12,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun modelDao(): ModelDao
    abstract fun ipcLogDao(): IpcLogDao
    abstract fun clientPolicyDao(): ClientPolicyDao
    abstract fun chatDao(): ChatDao
    abstract fun memoryDao(): MemorySnippetDao
    abstract fun performanceLogDao(): HardwarePerformanceLogDao
    abstract fun conversationDao(): ConversationDao

    companion object {
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN saved INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversations ADD COLUMN importedKey TEXT")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN signerDigest TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS memory_grants (packageName TEXT NOT NULL, memoryId INTEGER NOT NULL, PRIMARY KEY(packageName,memoryId), FOREIGN KEY(memoryId) REFERENCES memory_snippets(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_memory_grants_memoryId ON memory_grants(memoryId)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE client_policies ADD COLUMN taskScopes INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE client_policies ADD COLUMN primaryModelId INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN fallbackModelId INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN allowAppContext INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversations ADD COLUMN contextSummary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversations ADD COLUMN summaryThroughId INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE models ADD COLUMN isBaseModel INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE client_policies ADD COLUMN allowInference INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN allowReadMemory INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN allowWriteMemory INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN allowStructuredJson INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN customSystemPrompt TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE client_policies ADD COLUMN allowedMemoryCategories TEXT NOT NULL DEFAULT '*'")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS conversations (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, draft TEXT NOT NULL, groundingMode TEXT NOT NULL)")
                db.execSQL("INSERT INTO conversations (id,title,createdAt,updatedAt,draft,groundingMode) SELECT 1,'Previous chat',created,updated,'','OFF' FROM (SELECT MIN(timestamp) AS created,MAX(timestamp) AS updated,COUNT(*) AS count FROM chat_messages) WHERE count > 0")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN conversationId INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN sourcesJson TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN groundingStatus TEXT NOT NULL DEFAULT 'LOCAL'")
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN messageState TEXT NOT NULL DEFAULT 'COMPLETE'")
            }
        }
        internal val MIGRATIONS = arrayOf<Migration>(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12)

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "local_ai_core.db"
                ).addMigrations(*MIGRATIONS).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
