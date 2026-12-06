package com.example

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guard the broad IPC surface in addition to behavioral status/credential tests. */
class ConnectedAppsCloudBoundaryTest {
    @Test
    fun onlyChatCanDispatchContentToCloud() {
        val source = listOf(File("src/main/java/com/example"), File("app/src/main/java/com/example"))
            .first(File::isDirectory)
        for (subtree in listOf("ipc", "tasks")) {
            val files = File(source, subtree).walkTopDown().filter { it.extension == "kt" }.toList()
            assertTrue("Expected Kotlin sources in $subtree", files.isNotEmpty())
            files.forEach { file ->
                val code = file.readText()
                for (forbidden in listOf("com.example.cloud", "cloudStore", "cloudClient", "generateCloudText", "activeCloudSelection", "isCloudActive")) {
                    assertFalse("${file.name} must not invoke cloud: $forbidden", forbidden in code)
                }
            }
        }
    }
}
