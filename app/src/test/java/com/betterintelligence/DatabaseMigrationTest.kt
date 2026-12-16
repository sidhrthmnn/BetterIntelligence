package com.betterintelligence

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.betterintelligence.data.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseMigrationTest {
    @get:Rule val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun historicalSchemasUpgradeWithoutLosingData() {
        for (version in 5..11) {
            val name = "upgrade-$version"
            helper.createDatabase(name, version).apply {
                execSQL("INSERT INTO memory_snippets(title,content,category,sourceApp,isActive,timestamp) VALUES ('test','keep','Notes','Manual',1,1)")
                if (version < 8) {
                    execSQL("INSERT INTO chat_messages(role,content,timestamp,latencyMs,tokensPerSec,promptTokens,completionTokens,modelName) VALUES ('user','hello',1,0,0,0,0,'local')")
                }
                if (version <= 6) execSQL("INSERT INTO client_policies VALUES ('app','Name',1,0,5,0,20,0)")
                close()
            }
            helper.runMigrationsAndValidate(name, 12, true, *AppDatabase.MIGRATIONS).apply {
                fun value(sql: String) = query(sql).use { check(it.moveToFirst()); it.getString(0) }
                assertEquals("keep", value("SELECT content FROM memory_snippets"))
                if (version < 8) assertEquals("hello", value("SELECT content FROM chat_messages JOIN conversations ON conversationId=conversations.id"))
                if (version <= 6) assertEquals("1:0:0", value("SELECT isWhitelisted || ':' || allowReadMemory || ':' || allowWriteMemory FROM client_policies"))
                close()
            }
        }
    }
}
