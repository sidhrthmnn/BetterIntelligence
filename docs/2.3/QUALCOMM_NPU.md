# Qualcomm QNN NPU integration

The release branch includes LiteRT-LM 0.20, Qualcomm QNN 2.50 and the pinned LiteRT Dispatch 2.4 Android libraries. Use `-PbiQualcommNpu=false` for builds without QNN. An NPU requires a compatible LiteRT text export compiled for the device and a successful decode on that hardware. GGUF uses CPU, OpenCL or Vulkan.

## Packaging

Use Java 21 and `--no-configuration-cache`. Gradle verifies both Maven artifacts and extracts only the required dispatch, HTP, system, stub and Hexagon v79 libraries. The notices are included in the app’s license assets.

Libraries are extracted into the app native library directory. `libcdsprpc.so` is an optional OEM driver dependency. The x86_64/older Android CPU/GPU paths remain available.

## Compatibility and selection

Eligibility requires a QNN-enabled build, ARM64 Android 12+, `Build.SOC_MODEL` SM8750, text-model metadata declaring NPU / QUALCOMM / the same SM8750, all packaged libraries, and a resolvable FastRPC driver. Branding and filenames do not prove compatibility. Only v79/SM8750 is initially packaged; other Snapdragon generations need their own tested runtime profile.

The existing process-wide lifecycle gate protects the single shared session, including external Binder clients. AIDL stays unchanged. Switching happens between requests. A standard GGUF or CPU/GPU LiteRT file does not gain an NPU graph from QNN.

AUTO tests initialization, a deterministic short arithmetic answer and an input exceeding 128 tokens to exercise multiple prefill chunks. It compares genuinely compatible CPU/GPU/NPU paths by latency, speed, memory and thermal state. Cached results include firmware, file identity, checksum when available, QNN/dispatch/LiteRT policy, context and threads. Unfinished native attempts leave a persistent marker and cooldown. NPU availability is reported only after real decode validation.

RAM remains shared; admission includes weights, context/KV, runtime and FastRPC overhead. Allocation estimates need physical measurement. A file with a CPU graph can fall back. An NPU-only file gives a clear error asking for a standard CPU/GPU model; configured repository-level secondary recovery remains available. Partial generation is preserved rather than replaying another backend into it.

## First model to validate

Google's [Gemma 3 1B IT](https://huggingface.co/litert-community/Gemma3-1B-IT/tree/d448835d84411a08f577e25f3afebe528402d73b) includes `Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm`, 689,291,264 bytes, SHA-256 `1904ceff9591e7a140df3a672c800e8e7bee8337526484b00f69ccef4fa2d60a`. Obtain access through the publisher's Gemma license/access flow before staging/importing it. BI does not silently download or convert it, and it is not an ordinary recommended catalog entry yet.

Google’s [archived Gemma 4 E2B SM8750 export](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/blob/b3ca0d2f076785a8f4b2219ddbd2bdb99954eae1/gemma-4-E2B-it_qualcomm_sm8750.litertlm) has SHA-256 `41dd675fbe735b6029012b5576a5716bac614fd8156de0128db4c9dff3cebd4e` and a fixed 4,096-token allocation. The HONOR admission check stopped this file before decode due to available RAM. This test candidate is separate from the standard CPU/GPU Gemma 4 packages.

## Physical validation

1. Connect the unlocked HONOR SM8750 phone. Build isolated app/test packages with `-PbiValidationPackage=true -PbiIpcValidation=true -PbiQualcommNpu=true --no-configuration-cache`. Preserve the Play app and data.
2. Stage the exact licensed model in the validation app's `files/models/`, verify its full checksum, and run:

```text
adb shell am instrument -w -r -e testQualcommNpu true -e npuModel Gemma3-1B-IT_q4_ekv1280_sm8750.litertlm -e npuSha256 1904ceff9591e7a140df3a672c800e8e7bee8337526484b00f69ccef4fa2d60a -e class com.example.QualcommNpuDeviceTest#compiledModelRunsThroughQnnAndUnloadsCleanly com.aistudio.betterintelligence.mobile.validation.test/androidx.test.runner.AndroidJUnitRunner
```

3. Save `files/qualcomm-npu-validation.json` plus native logs proving HTP execution. Check long/short correctness, repeated requests, cancellation, unload/reload, and sustained thermal/memory behavior. Native driver crashes cannot be caught as Kotlin exceptions; quarantine prevents repeated automatic attempts after restart but does not isolate a crashing driver. Keep untested exports out of production.
4. Compare equivalent tasks with CPU/GPU on the phone and exercise TypeRight polish/edit/undo and fallback. Verify the signed bundle before enabling the flag for Play.

Unit tests/emulator checks can verify rejection, SoC mismatch, cache invalidation, cooldown and preserved CPU/Binder behavior. They cannot establish Qualcomm NPU speed or correctness.

References: [Google NPU LLM guide](https://developers.google.com/edge/litert/next/litert_lm_npu), [Kotlin API](https://github.com/google-ai-edge/LiteRT-LM/blob/main/docs/api/kotlin/getting_started.md), [Qualcomm runtime Maven distribution](https://repo.maven.apache.org/maven2/com/qualcomm/qti/qnn-runtime/2.50.0/).
