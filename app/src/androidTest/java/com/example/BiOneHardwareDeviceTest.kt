package com.example

import android.content.Context
import android.os.Build
import android.os.Debug
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.engine.GenerationParams
import com.example.engine.HardwareAnalyzer
import com.example.engine.HardwareTelemetry
import com.example.engine.InferenceEngine
import com.example.engine.LiteRtSession
import com.example.engine.ModelLibrary
import com.example.engine.NativeGguf
import com.example.engine.ProcessingMode
import com.example.engine.QualcommNpuSupport
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class BiOneHardwareDeviceTest {

    private fun samplePssMb(): Float {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        return info.totalPss / 1024f
    }

    private fun telemetryJson(t: HardwareTelemetry, output: String, pssAfterMb: Float) = JSONObject().apply {
        put("activeBackend", t.activeBackend)
        put("accelerationMode", t.accelerationMode)
        put("activeGpuLayers", t.activeGpuLayers)
        put("activeThreads", t.activeThreads)
        put("tokensPerSecond", t.tokensPerSecond.toDouble())
        put("timeToFirstTokenMs", t.timeToFirstTokenMs)
        put("promptEvaluationTimeMs", t.promptEvaluationTimeMs)
        put("promptTokens", t.promptTokens)
        put("completionTokens", t.completionTokens)
        put("memoryUsageMb", t.memoryUsageMb.toDouble())
        put("peakMemoryUsageMb", t.peakMemoryUsageMb.toDouble())
        put("kvCacheRamMb", t.kvCacheRamMb.toDouble())
        put("pssAfterMb", pssAfterMb.toDouble())
        put("modelLoadTimeMs", t.modelLoadTimeMs)
        put("backendInitializationMs", t.backendInitializationMs)
        put("backendDecision", t.backendDecision)
        put("backendStatus", t.backendStatus)
        put("fallbackCount", t.fallbackCount)
        put("lastFallback", t.lastFallback)
        put("output", output)
    }

    private fun extractNumberAnswer(text: String): String {
        val stripped = text.replace(Regex("<think>[\\s\\S]*?</think>"), " ").trim()
        val match = Regex("\\b102\\b").find(stripped)
        return match?.value ?: stripped
    }

    @Test
    fun verifyOpenClGpuLiteRtAndQnnOnHonorSm8750() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("testBiOneHardware") != "true") {
            return@runBlocking
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        check(context.packageName.endsWith(".validation"))

        val report = JSONObject()
        val prompt = "What is 51 + 51? Reply with just the number."
        val engine = InferenceEngine(context)

        try {
            engine.resetBackendDecisions()

            // 1. Hardware, OpenCL probe & QNN dispatch readiness
            val profile = HardwareAnalyzer.analyze(context)
            val ram = HardwareAnalyzer.detectRam(context)
            NativeGguf.ensureAvailable()
            val rawRuntimeInfo = NativeGguf.runtimeInfo(true).decodeToString()
            engine.refreshHardware()
            val caps = engine.hardware.capabilities.value

            val deviceJson = JSONObject().apply {
                put("manufacturer", profile.manufacturer)
                put("model", profile.deviceModel)
                put("androidVersion", profile.androidVersion)
                put("sdkInt", Build.VERSION.SDK_INT)
                put("socModel", if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "")
                put("cpuAbi", profile.cpuAbi)
                put("cpuCores", profile.cpuCores)
                put("totalRamMb", ram.totalRamMb)
                put("availableRamMb", ram.availableRamMb)
                put("safeModelRamLimitMb", ram.safeModelRamLimitMb)
                put("tier", profile.tier.name)
            }
            report.put("device", deviceJson)
            report.put("nativeRuntimeInfo", JSONObject(rawRuntimeInfo))
            report.put("capabilities", JSONObject().apply {
                put("gpuAvailable", caps.gpuAvailable)
                put("gpuBackend", caps.gpuBackend)
                put("gpuName", caps.gpuName)
                put("gpuReason", caps.gpuReason)
                put("gpuFreeBytes", caps.gpuFreeBytes)
                put("gpuTotalBytes", caps.gpuTotalBytes)
                put("npuAvailable", caps.npuAvailable)
                put("npuReason", caps.npuReason)
            })

            QualcommNpuSupport.configureDspSearchPath(context)
            val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
            val libsJson = JSONObject()
            for (libName in QualcommNpuSupport.libraries) {
                val f = File(nativeLibDir, libName)
                libsJson.put(libName, JSONObject().apply {
                    put("present", f.isFile)
                    put("bytes", if (f.isFile) f.length() else 0L)
                })
            }
            var cdsprpcLoaded = false
            var cdsprpcError = ""
            try {
                System.loadLibrary("cdsprpc")
                cdsprpcLoaded = true
            } catch (t: Throwable) {
                cdsprpcError = t.message.orEmpty()
            }
            val openClVendor = File("/vendor/lib64/libOpenCL.so")
            report.put("qnnReadiness", JSONObject().apply {
                put("qualcommNpuBuildConfig", BuildConfig.QUALCOMM_NPU_ENABLED)
                put("qualcommRuntimeVersion", QualcommNpuSupport.RUNTIME)
                put("nativeLibDir", nativeLibDir.absolutePath)
                put("libraries", libsJson)
                put("cdsprpcLoaded", cdsprpcLoaded)
                put("cdsprpcError", cdsprpcError)
                put("vendorOpenClExists", openClVendor.exists())
            })

            // 2. GGUF: BI-One-1.0-Q4_K_S.gguf (AUTO/OpenCL GPU + CPU comparison)
            val modelsDir = File(context.filesDir, "models")
            val ggufFile = File(modelsDir, "BI-One-1.0-Q4_K_S.gguf")
            val ggufReport = JSONObject().apply {
                put("filename", ggufFile.name)
                put("exists", ggufFile.isFile)
                put("bytes", if (ggufFile.isFile) ggufFile.length() else 0L)
                put("ramBeforeLoadMb", HardwareAnalyzer.detectRam(context).availableRamMb)
            }
            if (ggufFile.isFile) {
                engine.setProcessingMode(ProcessingMode.AUTO)
                val loadRes = engine.loadCustomGguf(ggufFile, "BI One 1.0")
                ggufReport.put("loadSuccess", loadRes.isSuccess)
                ggufReport.put("loadError", loadRes.exceptionOrNull()?.message ?: "")
                if (loadRes.isSuccess) {
                    val autoOut = engine.generateSync(
                        prompt,
                        GenerationParams(maxTokens = 64, contextSize = 2048, temperature = 0f, enableThinking = false)
                    )
                    ggufReport.put("auto", telemetryJson(engine.telemetry.value, autoOut, samplePssMb()))

                    engine.setProcessingMode(ProcessingMode.CPU)
                    val cpuOut = engine.generateSync(
                        prompt,
                        GenerationParams(
                            maxTokens = 64,
                            contextSize = 2048,
                            temperature = 0f,
                            processingOverride = ProcessingMode.CPU,
                            enableThinking = false
                        )
                    )
                    ggufReport.put("cpu", telemetryJson(engine.telemetry.value, cpuOut, samplePssMb()))
                }
                engine.setProcessingMode(ProcessingMode.AUTO)
                engine.unloadActiveModel()
                System.gc()
                Thread.sleep(500)
            }
            report.put("biOneGguf", ggufReport)

            // 3. LiteRT-LM 0.20.0: BI-One-1.0-int4.litertlm (ModelInfo + GPU + CPU)
            val litertFile = File(modelsDir, "BI-One-1.0-int4.litertlm")
            val catalogEntry = ModelLibrary.read(context).single { it.filename == "BI-One-1.0-int4.litertlm" }
            val litertReport = JSONObject().apply {
                put("filename", litertFile.name)
                put("exists", litertFile.isFile)
                put("bytes", if (litertFile.isFile) litertFile.length() else 0L)
                put("ramBeforeLoadMb", HardwareAnalyzer.detectRam(context).availableRamMb)
            }
            if (litertFile.isFile) {
                ModelInfo.from(litertFile.absolutePath).use { info ->
                    val npuInspect = QualcommNpuSupport.inspect(context, info)
                    val backends = JSONArray(info.supportedBackends(Modality.TEXT).map { it.name })
                    litertReport.put("modelInfo", JSONObject().apply {
                        put("supportedBackends", backends)
                        put("maxContextTokens", info.maxContextTokens())
                        put("isDynamicContext", info.isDynamicContext())
                        put("npuInspectCompatible", npuInspect.compatible)
                        put("npuInspectReason", npuInspect.reason)
                    })
                    report.getJSONObject("qnnReadiness").apply {
                        put("biOneInt4SupportedBackends", backends)
                        put("biOneInt4NpuCompatible", npuInspect.compatible)
                        put("biOneInt4NpuReason", npuInspect.reason)
                    }
                }

                // Probe LiteRtSession directly for GPU availability reason cleanly first
                try {
                    LiteRtSession(
                        context = context,
                        file = litertFile
                    ).use { probe ->
                        litertReport.put("sessionCapabilities", JSONObject().apply {
                            put("supportsGpu", probe.supportsGpu)
                            put("gpuReason", probe.gpuReason)
                            put("supportsCpu", probe.supportsCpu)
                            put("supportsNpu", probe.supportsNpu)
                            put("npuReason", probe.npuReason)
                            put("dynamicContext", probe.dynamicContext)
                            put("maximumContext", probe.maximumContext)
                        })
                    }
                } catch (t: Throwable) {
                    litertReport.put("sessionProbeError", t.message ?: t.javaClass.simpleName)
                }

                // Attempt GPU load via InferenceEngine
                engine.setProcessingMode(ProcessingMode.GPU)
                val gpuLoad = engine.loadLiteRt(
                    litertFile,
                    catalogEntry.name,
                    catalogEntry.sha256Checksum.orEmpty(),
                    catalogEntry.quantization,
                    catalogEntry.contextLength,
                    ProcessingMode.GPU
                )
                val gpuJson = JSONObject().apply {
                    put("loadSuccess", gpuLoad.isSuccess)
                    put("loadError", gpuLoad.exceptionOrNull()?.message ?: "")
                }
                if (gpuLoad.isSuccess) {
                    try {
                        val outGpu = engine.generateSync(
                            prompt,
                            GenerationParams(
                                maxTokens = 64,
                                contextSize = 2048,
                                temperature = 0f,
                                processingOverride = ProcessingMode.GPU,
                                enableThinking = false
                            )
                        )
                        gpuJson.put("run", telemetryJson(engine.telemetry.value, outGpu, samplePssMb()))
                    } catch (t: Throwable) {
                        gpuJson.put("generateError", t.message ?: t.javaClass.simpleName)
                    }
                    engine.unloadActiveModel()
                    System.gc()
                    Thread.sleep(500)
                }
                litertReport.put("gpu", gpuJson)

                // Attempt CPU load via InferenceEngine
                engine.setProcessingMode(ProcessingMode.CPU)
                val cpuLoad = engine.loadLiteRt(
                    litertFile,
                    catalogEntry.name,
                    catalogEntry.sha256Checksum.orEmpty(),
                    catalogEntry.quantization,
                    catalogEntry.contextLength,
                    ProcessingMode.CPU
                )
                val cpuJson = JSONObject().apply {
                    put("loadSuccess", cpuLoad.isSuccess)
                    put("loadError", cpuLoad.exceptionOrNull()?.message ?: "")
                }
                if (cpuLoad.isSuccess) {
                    try {
                        val outCpu = engine.generateSync(
                            prompt,
                            GenerationParams(
                                maxTokens = 64,
                                contextSize = 2048,
                                temperature = 0f,
                                processingOverride = ProcessingMode.CPU,
                                enableThinking = false
                            )
                        )
                        cpuJson.put("run", telemetryJson(engine.telemetry.value, outCpu, samplePssMb()))
                    } catch (t: Throwable) {
                        cpuJson.put("generateError", t.message ?: t.javaClass.simpleName)
                    }
                    engine.unloadActiveModel()
                }
                engine.setProcessingMode(ProcessingMode.AUTO)
                litertReport.put("cpu", cpuJson)
            }
            report.put("biOneLiteRt", litertReport)
        } finally {
            engine.unloadActiveModel()
            val text = report.toString(2)
            File(context.filesDir, "honor_sm8750_gpu_npu_report.json").writeText(text)
            context.getExternalFilesDir(null)?.let { extDir ->
                extDir.mkdirs()
                File(extDir, "honor_sm8750_gpu_npu_report.json").writeText(text)
            }
            android.util.Log.i("BiOneHardwareDeviceTest", "REPORT_JSON_BEGIN\n$text\nREPORT_JSON_END")
        }

        // Strict assertions after writing the full diagnostic report
        assertTrue("Qualcomm NPU build flag must be enabled", BuildConfig.QUALCOMM_NPU_ENABLED)
        assertEquals("SM8750", Build.SOC_MODEL.uppercase())
        assertTrue("cdsprpc FastRPC must load", report.getJSONObject("qnnReadiness").getBoolean("cdsprpcLoaded"))
        for (libName in QualcommNpuSupport.libraries) {
            assertTrue(
                "Missing native library $libName",
                report.getJSONObject("qnnReadiness").getJSONObject("libraries").getJSONObject(libName).getBoolean("present")
            )
        }

        val capsObj = report.getJSONObject("capabilities")
        assertTrue("Adreno 830 OpenCL GPU must be detected", capsObj.getBoolean("gpuAvailable"))
        assertEquals("OpenCL", capsObj.getString("gpuBackend"))

        val gguf = report.getJSONObject("biOneGguf")
        assertTrue("BI-One-1.0-Q4_K_S.gguf must be staged", gguf.getBoolean("exists"))
        assertTrue("BI-One-1.0-Q4_K_S.gguf failed to load: ${gguf.optString("loadError")}", gguf.getBoolean("loadSuccess"))
        val ggufAuto = gguf.getJSONObject("auto")
        assertEquals("GPU", ggufAuto.getString("activeBackend"))
        assertTrue(
            "Expected GPU (OpenCL) accelerationMode, got ${ggufAuto.optString("accelerationMode")}",
            ggufAuto.optString("accelerationMode").contains("OpenCL")
        )
        assertTrue("Expected gpuLayers > 0, got ${ggufAuto.getInt("activeGpuLayers")}", ggufAuto.getInt("activeGpuLayers") > 0)
        assertEquals("102", extractNumberAnswer(ggufAuto.getString("output")))

        val litert = report.getJSONObject("biOneLiteRt")
        assertTrue("BI-One-1.0-int4.litertlm must be staged", litert.getBoolean("exists"))
        val litertGpuOk = litert.optJSONObject("gpu")?.optJSONObject("run")?.let {
            extractNumberAnswer(it.optString("output")) == "102"
        } == true
        val litertCpuOk = litert.optJSONObject("cpu")?.optJSONObject("run")?.let {
            extractNumberAnswer(it.optString("output")) == "102"
        } == true
        assertTrue("LiteRT-LM BI-One-1.0-int4.litertlm must answer 102 on GPU or CPU", litertGpuOk || litertCpuOk)
    }
}
