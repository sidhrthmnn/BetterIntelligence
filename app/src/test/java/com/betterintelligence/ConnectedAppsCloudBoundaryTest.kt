package com.betterintelligence

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guard the IPC & task surfaces so connected apps never inherit global chat cloud mode. */
class ConnectedAppsCloudBoundaryTest {
    @Test
    fun connectedAppsCannotInheritGlobalChatCloud() {
        val source = listOf(File("src/main/java/com/betterintelligence"), File("app/src/main/java/com/betterintelligence"))
            .first(File::isDirectory)
        for (subtree in listOf("ipc", "tasks")) {
            val files = File(source, subtree).walkTopDown().filter { it.extension == "kt" }.toList()
            assertTrue("Expected Kotlin sources in $subtree", files.isNotEmpty())
            files.forEach { file ->
                val code = file.readText()
                for (forbidden in listOf(
                    "com.betterintelligence.cloud",
                    "cloudStore",
                    "cloudClient",
                    "generateCloudText",
                    "activeCloudSelection",
                    "activeCloudOrNull",
                    "isCloudActive",
                    "activeCloudConfig"
                )) {
                    assertFalse("${file.name} must not bypass per-app assignment: $forbidden", forbidden in code)
                }
            }
        }
    }
}
