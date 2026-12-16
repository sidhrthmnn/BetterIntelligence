package com.betterintelligence

import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.betterintelligence.data.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.runner.RunWith

/** Emulator-only setup for testing sample-client across real Android UIDs. */
@RunWith(AndroidJUnit4::class)
class ServiceIntegrationSetupTest {
    @Test fun prepare() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repository = AiCoreRepository.getInstance(context)
        val arguments = InstrumentationRegistry.getArguments()
        val modelName = if (arguments.getString("fixtureModel") == "smol") "SmolLM2 360M Instruct" else "Qwen 2.5 0.5B Instruct"
        val models = kotlinx.coroutines.withTimeout(300_000) {
            repository.allModels.first { list ->
                list.count { !it.isCustom } == com.betterintelligence.engine.ModelLibrary.read(context).size &&
                    list.any { it.name == modelName && it.isInstalled }
            }
        }
        repository.switchActiveModel(models.first { it.name == modelName })
        val sample = if (context.packageName.endsWith(".validation")) "com.example.betterclient.rustvalidation" else "com.example.betterclient"
        if (arguments.getString("approveSample") == "true") {
            repository.updatePolicy(ClientAppPolicyEntity(sample, "Example AI client", isWhitelisted = true,
                isBlocked = arguments.getString("blockSample") == "true",
                allowInference = arguments.getString("disableInference") != "true",
                rateLimitPerMin = arguments.getString("requestLimit")?.toIntOrNull() ?: 60))
        } else {
            repository.deletePolicy(sample)
        }
        Unit
    }
}
