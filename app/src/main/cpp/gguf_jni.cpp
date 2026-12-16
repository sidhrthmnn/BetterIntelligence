#include <jni.h>
#include <llama.h>
#include <ggml-backend.h>
#include <android/log.h>
#include <dlfcn.h>
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include <algorithm>
#include <chrono>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include <sstream>
#include <atomic>
#include <cstdio>
#include <cmath>
#include <cstdint>
#include <cstring>

namespace {
std::mutex guard;
std::once_flag initialized;
using Model = std::unique_ptr<llama_model, decltype(&llama_model_free)>;
Model model(nullptr, llama_model_free);
std::string path;
int loadedLayers = 0;
std::atomic<int> observedLayers{0};
ggml_backend_dev_t gpu = nullptr;
bool probed = false;
std::string gpuReason = "Not probed", gpuName, gpuBackend;
size_t gpuFree = 0, gpuTotal = 0;

void initialize() {
    std::call_once(initialized, [] {
        llama_log_set([](ggml_log_level level, const char *text, void *) {
            int layers = 0, total = 0;
            const char *offload = strstr(text, "offloaded ");
            if (offload && sscanf(offload, "offloaded %d/%d layers", &layers, &total) == 2) observedLayers = layers;
            __android_log_write(level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, "BetterGguf", text);
        }, nullptr);
        if (!ggml_backend_load("libggml-cpu.so")) throw std::runtime_error("Packaged CPU backend could not be loaded");
        llama_backend_init();
    });
}

bool probeOpenCl(std::string &outReason) {
    gpuFree = 0; gpuTotal = 0; gpuBackend.clear(); gpuName.clear();
    void *loader = dlopen("libOpenCL.so", RTLD_NOW | RTLD_LOCAL);
    if (!loader) { outReason = "Android OpenCL runtime unavailable"; return false; }
    struct Close { void *p; ~Close() { dlclose(p); } } close{loader};
    using cl_int = int32_t;
    using cl_uint = uint32_t;
    using cl_ulong = uint64_t;
    using cl_platform_id = void *;
    using cl_device_id = void *;
    using PfnGetPlatforms = cl_int (*)(cl_uint, cl_platform_id *, cl_uint *);
    using PfnGetDevices = cl_int (*)(cl_platform_id, cl_ulong, cl_uint, cl_device_id *, cl_uint *);
    using PfnGetDeviceInfo = cl_int (*)(cl_device_id, cl_uint, size_t, void *, size_t *);
    constexpr cl_ulong BI_CL_DEVICE_TYPE_GPU = 1ULL << 2;
    constexpr cl_uint BI_CL_DEVICE_NAME = 0x102B;
    constexpr cl_uint BI_CL_DEVICE_VERSION = 0x102F;
    constexpr cl_uint BI_CL_DRIVER_VERSION = 0x102D;
    auto getPlatforms = reinterpret_cast<PfnGetPlatforms>(dlsym(loader, "clGetPlatformIDs"));
    auto getDevices = reinterpret_cast<PfnGetDevices>(dlsym(loader, "clGetDeviceIDs"));
    auto getDeviceInfo = reinterpret_cast<PfnGetDeviceInfo>(dlsym(loader, "clGetDeviceInfo"));
    if (!getPlatforms || !getDevices || !getDeviceInfo) { outReason = "OpenCL discovery symbols unavailable"; return false; }
    cl_uint nPlatforms = 0;
    if (getPlatforms(0, nullptr, &nPlatforms) != 0 || nPlatforms == 0) { outReason = "No OpenCL platform found"; return false; }
    std::vector<cl_platform_id> platforms(std::min<cl_uint>(nPlatforms, 8));
    if (getPlatforms(static_cast<cl_uint>(platforms.size()), platforms.data(), &nPlatforms) != 0) { outReason = "OpenCL platform enumeration failed"; return false; }
    std::string detectedName;
    for (cl_uint p = 0; p < std::min<cl_uint>(nPlatforms, platforms.size()); ++p) {
        cl_uint nDevices = 0;
        if (getDevices(platforms[p], BI_CL_DEVICE_TYPE_GPU, 0, nullptr, &nDevices) != 0 || nDevices == 0) continue;
        std::vector<cl_device_id> devs(std::min<cl_uint>(nDevices, 4));
        if (getDevices(platforms[p], BI_CL_DEVICE_TYPE_GPU, static_cast<cl_uint>(devs.size()), devs.data(), &nDevices) != 0) continue;
        for (cl_uint d = 0; d < std::min<cl_uint>(nDevices, devs.size()); ++d) {
            char name[256] = {}, version[128] = {}, driver[128] = {};
            getDeviceInfo(devs[d], BI_CL_DEVICE_NAME, sizeof(name) - 1, name, nullptr);
            getDeviceInfo(devs[d], BI_CL_DEVICE_VERSION, sizeof(version) - 1, version, nullptr);
            getDeviceInfo(devs[d], BI_CL_DRIVER_VERSION, sizeof(driver) - 1, driver, nullptr);
            std::string devStr = name;
            if (devStr.find("SwiftShader") != std::string::npos || devStr.find("llvmpipe") != std::string::npos) continue;
            detectedName = devStr.empty() ? std::string("OpenCL GPU") : devStr;
            if (driver[0]) detectedName += std::string(" (OpenCL, ") + driver + ")";
            break;
        }
        if (!detectedName.empty()) break;
    }
    if (detectedName.empty()) { outReason = "No hardware OpenCL GPU device"; return false; }
    try {
        auto reg = ggml_backend_load("libggml-opencl.so");
        if (!reg || ggml_backend_reg_dev_count(reg) == 0) { outReason = "Packaged OpenCL backend could not register device"; return false; }
        auto candidate = ggml_backend_reg_dev_get(reg, 0);
        auto backend = ggml_backend_dev_init(candidate, nullptr);
        if (!backend) { outReason = "OpenCL backend initialisation failed"; return false; }
        ggml_backend_free(backend);
        gpu = candidate;
        gpuBackend = "OpenCL";
        gpuName = detectedName;
        ggml_backend_dev_memory(gpu, &gpuFree, &gpuTotal);
        outReason = "OpenCL runtime ready; model compatibility needs a successful load and decode";
        return true;
    } catch (const std::exception &e) {
        gpu = nullptr; gpuBackend.clear(); gpuName.clear(); gpuFree = 0; gpuTotal = 0;
        outReason = e.what();
        return false;
    }
}

bool probeVulkan(std::string &outReason) {
    gpuFree = 0; gpuTotal = 0; gpuBackend.clear(); gpuName.clear();
    void *loader = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    if (!loader) { outReason = "Android Vulkan loader unavailable"; return false; }
    struct Close { void *p; ~Close() { dlclose(p); } } close{loader};
    auto get = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(loader, "vkGetInstanceProcAddr"));
    if (!get) { outReason = "Vulkan entry point unavailable"; return false; }
    auto versionFn = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(get(nullptr, "vkEnumerateInstanceVersion"));
    uint32_t version = 0;
    if (!versionFn || versionFn(&version) != VK_SUCCESS || version < VK_API_VERSION_1_2) {
        outReason = "Packaged backend requires Vulkan 1.2"; return false;
    }
    VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO}; app.apiVersion = VK_API_VERSION_1_2;
    VkInstanceCreateInfo info{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO}; info.pApplicationInfo = &app;
    auto create = reinterpret_cast<PFN_vkCreateInstance>(get(nullptr, "vkCreateInstance"));
    VkInstance instance = VK_NULL_HANDLE;
    if (!create || create(&info, nullptr, &instance) != VK_SUCCESS) { outReason = "Vulkan instance creation failed"; return false; }
    auto destroy = reinterpret_cast<PFN_vkDestroyInstance>(get(instance, "vkDestroyInstance"));
    struct Instance { VkInstance i; PFN_vkDestroyInstance d; ~Instance() { if (d) d(i, nullptr); } } cleanup{instance, destroy};
    if (!destroy) { outReason = "Vulkan instance cleanup entry point missing"; return false; }
    auto enumerate = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(get(instance, "vkEnumeratePhysicalDevices"));
    auto properties = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(get(instance, "vkGetPhysicalDeviceProperties"));
    auto features = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(get(instance, "vkGetPhysicalDeviceFeatures2"));
    auto queues = reinterpret_cast<PFN_vkGetPhysicalDeviceQueueFamilyProperties>(get(instance, "vkGetPhysicalDeviceQueueFamilyProperties"));
    if (!enumerate || !properties || !features || !queues) { outReason = "Required Vulkan 1.2 entry points missing"; return false; }
    uint32_t count = 0;
    if (enumerate(instance, &count, nullptr) != VK_SUCCESS || count == 0) { outReason = "No Vulkan device"; return false; }
    std::vector<VkPhysicalDevice> devices(count);
    if (enumerate(instance, &count, devices.data()) != VK_SUCCESS) { outReason = "Cannot enumerate Vulkan devices"; return false; }
    int selected = -1;
    outReason = "No hardware Vulkan 1.2 compute device with 16-bit storage";
    std::string detectedName;
    for (uint32_t i = 0; i < count; ++i) {
        VkPhysicalDeviceProperties props{}; properties(devices[i], &props);
        if (props.deviceType == VK_PHYSICAL_DEVICE_TYPE_CPU) { outReason = std::string("Software Vulkan is not GPU acceleration: ") + props.deviceName; continue; }
        if (props.apiVersion < VK_API_VERSION_1_2) continue;
        std::string name = props.deviceName;
        if (name.find("SwiftShader") != std::string::npos || name.find("llvmpipe") != std::string::npos) continue;
        VkPhysicalDeviceVulkan11Features f11{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES};
        VkPhysicalDeviceFeatures2 f{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2}; f.pNext = &f11;
        features(devices[i], &f);
        if (!f11.storageBuffer16BitAccess) continue;
        uint32_t n = 0; queues(devices[i], &n, nullptr);
        std::vector<VkQueueFamilyProperties> families(n); queues(devices[i], &n, families.data());
        if (std::none_of(families.begin(), families.end(), [](const auto &q) { return q.queueCount && (q.queueFlags & VK_QUEUE_COMPUTE_BIT); })) continue;
        selected = i; detectedName = name + " (driver " + std::to_string(props.driverVersion) + ", API " + std::to_string(props.apiVersion) + ")"; break;
    }
    if (selected < 0) return false;
    setenv("GGML_VK_VISIBLE_DEVICES", std::to_string(selected).c_str(), 1);
    try {
        auto reg = ggml_backend_load("libggml-vulkan.so");
        if (!reg || ggml_backend_reg_dev_count(reg) == 0) { outReason = "Packaged Vulkan backend rejected device"; return false; }
        auto candidate = ggml_backend_reg_dev_get(reg, 0);
        // This creates the real backend/logical device. Model operators are
        // checked separately by preparing and decoding a warm-up graph.
        auto backend = ggml_backend_dev_init(candidate, nullptr);
        if (!backend) { outReason = "Vulkan backend initialisation failed"; return false; }
        ggml_backend_free(backend);
        gpu = candidate;
        gpuBackend = "Vulkan";
        gpuName = detectedName;
        ggml_backend_dev_memory(gpu, &gpuFree, &gpuTotal);
        outReason = "Vulkan runtime ready; model compatibility needs a successful load and decode";
        return true;
    } catch (const std::exception &e) {
        gpu = nullptr; gpuBackend.clear(); gpuName.clear(); gpuFree = 0; gpuTotal = 0;
        outReason = e.what();
        return false;
    }
}

// Preflight before upstream registration, which aborts on a pre-1.2 loader.
// Prefer Adreno-tuned OpenCL when hardware OpenCL GPU is available, and fall
// back to Vulkan 1.2 compute devices. Software drivers are excluded in both.
void probeGpu() {
    if (probed) return;
    probed = true;
    std::string clReason, vkReason;
    if (probeOpenCl(clReason)) { gpuReason = clReason; return; }
    if (probeVulkan(vkReason)) { gpuReason = vkReason; return; }
    gpuReason = "OpenCL: " + clReason + "; Vulkan: " + vkReason;
}

std::string quoted(const std::string &s) {
    std::string out = "\"";
    for (unsigned char c : s) { if (c == '"' || c == '\\') out += '\\'; if (c >= 32) out += c; }
    return out + "\"";
}
std::string bytes(JNIEnv *env, jbyteArray array) {
    std::string value(env->GetArrayLength(array), '\0');
    env->GetByteArrayRegion(array, 0, value.size(), reinterpret_cast<jbyte *>(value.data()));
    return value;
}
jbyteArray array(JNIEnv *env, const std::string &text) {
    auto result = env->NewByteArray(text.size());
    if (result) env->SetByteArrayRegion(result, 0, text.size(), reinterpret_cast<const jbyte *>(text.data()));
    return result;
}
void fail(JNIEnv *env, const std::exception &error) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.what());
}
// A token can end inside a UTF-8 code point. Send only complete characters.
size_t utf8Prefix(const std::string &text) {
    size_t end = text.size();
    if (!end) return 0;
    size_t start = end - 1;
    while (start > 0 && (static_cast<unsigned char>(text[start]) & 0xC0) == 0x80) --start;
    const auto lead = static_cast<unsigned char>(text[start]);
    size_t length = lead < 0x80 ? 1 : lead < 0xE0 ? 2 : lead < 0xF0 ? 3 : 4;
    return end - start < length ? start : end;
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_betterintelligence_engine_NativeGguf_runtimeInfo(JNIEnv *env, jobject, jboolean allowGpuProbe) {
    try {
        std::lock_guard<std::mutex> lock(guard);
        initialize(); if (allowGpuProbe) probeGpu();
        if (gpu) ggml_backend_dev_memory(gpu, &gpuFree, &gpuTotal);
        std::ostringstream json;
        json << "{\"gpuAvailable\":" << (gpu ? "true" : "false") << ",\"gpuBackend\":" << quoted(gpuBackend)
             << ",\"gpuName\":" << quoted(gpuName)
             << ",\"gpuReason\":" << quoted(gpuReason) << ",\"gpuFreeBytes\":" << gpuFree
             << ",\"gpuTotalBytes\":" << gpuTotal << ",\"cpuBuild\":" << quoted(llama_print_system_info()) << "}";
        return array(env, json.str());
    } catch (const std::exception &e) { fail(env, e); return nullptr; }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_betterintelligence_engine_NativeGguf_prepare(JNIEnv *env, jobject, jbyteArray pathBytes, jint gpuLayers, jint threads, jint contextSize) {
    try {
        std::lock_guard<std::mutex> lock(guard);
        initialize();
        const auto next = bytes(env, pathBytes);
        if (model && path == next && loadedLayers == gpuLayers) return loadedLayers;
        // Release previous weights before allocating another model.
        model.reset(); path.clear(); loadedLayers = 0; observedLayers = 0;
        auto params = llama_model_default_params();
        if (gpuLayers > 0) { probeGpu(); if (!gpu) throw std::runtime_error(gpuReason); }
        ggml_backend_dev_t selected[] = {gpuLayers > 0 ? gpu : nullptr, nullptr};
        params.devices = selected;
        params.n_gpu_layers = std::max(0, gpuLayers); params.load_mode = LLAMA_LOAD_MODE_MMAP;
        model.reset(llama_model_load_from_file(next.c_str(), params));
        if (!model) throw std::runtime_error("Cannot load GGUF weights; check format and available memory");
        try {
            if (gpuLayers > 0) {
                if (observedLayers <= 0) throw std::runtime_error("Model loaded without any GPU layers");
                auto cp = llama_context_default_params();
                struct Proof { ggml_backend_dev_t device; int matrixOps = 0; } proof{gpu};
                cp.cb_eval = [](ggml_tensor *tensor, bool ask, void *data) -> bool {
                    const bool matrix = tensor->op == GGML_OP_MUL_MAT || tensor->op == GGML_OP_MUL_MAT_ID;
                    if (ask) return matrix;
                    auto *p = static_cast<Proof *>(data);
                    auto *buffer = tensor->buffer;
                    if (!buffer && tensor->view_src) buffer = tensor->view_src->buffer;
                    if (matrix && buffer && ggml_backend_buft_get_device(ggml_backend_buffer_get_type(buffer)) == p->device) ++p->matrixOps;
                    return true;
                };
                cp.cb_eval_user_data = &proof;
                cp.n_ctx = contextSize; cp.n_batch = 32; cp.n_ubatch = 32;
                cp.n_threads = threads; cp.n_threads_batch = threads;
                using Context = std::unique_ptr<llama_context, decltype(&llama_free)>;
                Context warmup(llama_init_from_model(model.get(), cp), llama_free);
                const char *tag = gpuBackend.empty() ? "GPU" : gpuBackend.c_str();
                if (!warmup) throw std::runtime_error(std::string(tag) + " context allocation failed");
                llama_token token = llama_vocab_bos(llama_model_get_vocab(model.get()));
                if (token < 0) token = 0;
                if (llama_decode(warmup.get(), llama_batch_get_one(&token, 1))) throw std::runtime_error(std::string(tag) + " model warm-up failed");
                llama_synchronize(warmup.get());
                if (proof.matrixOps == 0) throw std::runtime_error(std::string(tag) + " warm-up executed no GPU matrix operations; using CPU");
                __android_log_print(ANDROID_LOG_INFO, "BetterGguf", "Verified %s: %d offloaded layers, %d GPU matrix operations", tag, observedLayers.load(), proof.matrixOps);
            }
        } catch (...) { model.reset(); throw; }
        path = next;
        loadedLayers = observedLayers;
        return loadedLayers;
    } catch (const std::exception &e) { fail(env, e); return 0; }
}

extern "C" JNIEXPORT void JNICALL
Java_com_betterintelligence_engine_NativeGguf_release(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(guard);
    model.reset(); path.clear(); loadedLayers = 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_betterintelligence_engine_NativeGguf_countTokens(JNIEnv *env, jobject, jbyteArray textBytes) {
    std::lock_guard<std::mutex> lock(guard);
    if (!model) return -1;
    const auto text = bytes(env, textBytes);
    if (text.empty()) return 0;
    const int count = llama_tokenize(llama_model_get_vocab(model.get()), text.data(), text.size(), nullptr, 0, false, false);
    return count < 0 ? -count : count;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_betterintelligence_engine_NativeGguf_generateWithThinking(JNIEnv *env, jobject, jbyteArray promptBytes,
        jbyteArray systemBytes, jobject observer, jint maxTokens, jint threads, jint contextSize,
        jfloat temperature, jfloat topP, jint topK, jint timeoutMs,
        jobjectArray historyRoles, jobjectArray historyContents, jboolean enableThinking,
        jint promptBatch, jboolean quantizedKeys) {
    try {
        std::lock_guard<std::mutex> lock(guard);
        if (!model) throw std::runtime_error("No GGUF model selected");
        auto observerClass = env->GetObjectClass(observer);
        auto cancelled = env->GetMethodID(observerClass, "isCancelled", "()Z");
        auto onText = env->GetMethodID(observerClass, "onText", "([BII)V");
        auto resourceThreads = env->GetMethodID(observerClass, "resourceThreads", "()I");
        auto onPerformance = env->GetMethodID(observerClass, "onPerformance", "(DDII)V");
        auto expansion = env->GetMethodID(observerClass, "allowResponseExpansion", "()Z");
        auto onOutputLimit = env->GetMethodID(observerClass, "onOutputLimit", "(ZI)V");
        auto onMemoryPlan = env->GetMethodID(observerClass, "onMemoryPlan", "(IZ)V");
        const bool autoExpand = env->CallBooleanMethod(observer, expansion);
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeoutMs);
        auto check = [&] {
            if (env->ExceptionCheck()) throw std::runtime_error("Callback failed");
            if (env->CallBooleanMethod(observer, cancelled)) throw std::runtime_error("Inference cancelled");
            if (std::chrono::steady_clock::now() >= deadline) throw std::runtime_error("Inference timed out; try a shorter prompt");
        };
        check();
        const auto user = bytes(env, promptBytes);
        const auto system = bytes(env, systemBytes);
        std::vector<llama_chat_message> messages;
        // Preserve roles so instruction models receive the system prompt in their native template.
        // llama.cpp merges system text into the user turn for templates such as Gemma.
        if (!system.empty()) messages.push_back({"system", system.c_str()});
        const auto historyCount = env->GetArrayLength(historyRoles);
        if (historyCount > 24 || env->GetArrayLength(historyContents) != historyCount)
            throw std::runtime_error("Invalid conversation history");
        std::vector<std::string> roles, contents;
        roles.reserve(historyCount); contents.reserve(historyCount);
        size_t historyBytes = 0;
        for (jsize i = 0; i < historyCount; ++i) {
            auto roleBytes = static_cast<jbyteArray>(env->GetObjectArrayElement(historyRoles, i));
            auto contentBytes = static_cast<jbyteArray>(env->GetObjectArrayElement(historyContents, i));
            roles.push_back(bytes(env, roleBytes)); contents.push_back(bytes(env, contentBytes));
            env->DeleteLocalRef(roleBytes); env->DeleteLocalRef(contentBytes);
            if (roles.back() != "user" && roles.back() != "assistant")
                throw std::runtime_error("Invalid conversation role");
            historyBytes += contents.back().size();
            if (historyBytes > 32768) throw std::runtime_error("Conversation context is too large");
        }
        for (jsize i = 0; i < historyCount; ++i) messages.push_back({roles[i].c_str(), contents[i].c_str()});
        messages.push_back({"user", user.c_str()});
        const auto *chatTemplate = llama_model_chat_template(model.get(), nullptr);
        if (!chatTemplate) throw std::runtime_error("Model has no chat template; import an instruction model");
        std::vector<char> formatted;
        int size;
        char architecture[64] = {};
        llama_model_meta_val_str(model.get(), "general.architecture", architecture, sizeof(architecture));
        if (std::string(architecture) == "gemma4" && std::string(chatTemplate).find("<|turn>") != std::string::npos) {
            // llama_chat_apply_template's legacy formatter does not implement
            // Gemma 4. Use Google's documented format, enabling <|think|> only when requested.
            // BOS is added once by llama_tokenize below.
            // https://ai.google.dev/gemma/docs/core/prompt-formatting-gemma4
            std::string text;
            const std::string effectiveSystem = enableThinking
                ? (system.empty() ? std::string("<|think|>") : "<|think|>\n" + system)
                : system;
            if (!effectiveSystem.empty()) text += "<|turn>system\n" + effectiveSystem + "<turn|>\n";
            for (jsize i = 0; i < historyCount; ++i)
                text += "<|turn>" + (roles[i] == "assistant" ? std::string("model") : roles[i]) + "\n" + contents[i] + "<turn|>\n";
            text += "<|turn>user\n" + user + "<turn|>\n<|turn>model\n";
            formatted.assign(text.begin(), text.end());
            size = static_cast<int>(formatted.size());
        } else {
            size = llama_chat_apply_template(chatTemplate, messages.data(), messages.size(), true, nullptr, 0);
            if (size <= 0) throw std::runtime_error("Unsupported chat template");
            formatted.resize(size + 1);
            size = llama_chat_apply_template(chatTemplate, messages.data(), messages.size(), true, formatted.data(), formatted.size());
            if (size <= 0 || size > static_cast<int>(formatted.size())) throw std::runtime_error("Cannot format prompt");
            // Match the model publisher's documented thinking/non-thinking prefix
            // only when this model's own template declares enable_thinking.
            const std::string arch(architecture), tmpl(chatTemplate);
            const std::string prompt(formatted.data(), size);
            const std::string suffix = "<|im_start|>assistant\n";
            if ((arch == "qwen3" || arch == "qwen35" || arch == "smollm3" || arch == "lfm3") && tmpl.find("enable_thinking") != std::string::npos &&
                prompt.size() >= suffix.size() && prompt.compare(prompt.size() - suffix.size(), suffix.size(), suffix) == 0) {
                const std::string thinkPrefix = enableThinking
                    ? "<think>\n"
                    : (arch == "lfm3" ? "<think></think>" : "<think>\n\n</think>\n\n");
                const std::string text = prompt + thinkPrefix;
                formatted.assign(text.begin(), text.end()); size = static_cast<int>(formatted.size());
            }
        }
        const auto *vocab = llama_model_get_vocab(model.get());
        int count = -llama_tokenize(vocab, formatted.data(), size, nullptr, 0, true, true);
        if (count <= 0 || count + maxTokens > contextSize) throw std::runtime_error("Prompt exceeds context; shorten it or reduce output tokens");
        std::vector<llama_token> tokens(count);
        if (llama_tokenize(vocab, formatted.data(), size, tokens.data(), count, true, true) != count)
            throw std::runtime_error("Tokenization failed");
        auto params = llama_context_default_params();
        const int batchSize = std::clamp<int>(promptBatch, 16, 128);
        params.n_ctx = contextSize; params.n_batch = batchSize; params.n_ubatch = batchSize;
        params.n_threads = threads; params.n_threads_batch = threads;
        params.no_perf = false;
        const std::string architectureName(architecture);
        const int heads = llama_model_n_head(model.get());
        const int headSize = heads > 0 ? llama_model_n_embd(model.get()) / heads : 0;
        const bool compatibleKeys = architectureName == "llama" || architectureName == "qwen2" ||
            architectureName == "qwen3" || architectureName == "smollm3";
        bool usingQuantizedKeys = quantizedKeys && loadedLayers == 0 && compatibleKeys &&
            headSize > 0 && headSize % ggml_blck_size(GGML_TYPE_Q8_0) == 0;
        if (usingQuantizedKeys) params.type_k = GGML_TYPE_Q8_0;
        using Context = std::unique_ptr<llama_context, decltype(&llama_free)>;
        Context context(llama_init_from_model(model.get(), params), llama_free);
        if (!context && usingQuantizedKeys) {
            usingQuantizedKeys = false;
            params.type_k = GGML_TYPE_F16;
            context.reset(llama_init_from_model(model.get(), params));
        }
        if (!context) throw std::runtime_error("Not enough memory for inference context");
        if (onMemoryPlan) env->CallVoidMethod(observer, onMemoryPlan, batchSize, static_cast<jboolean>(usingQuantizedKeys));
        auto resources = [&] {
            check();
            int current = env->CallIntMethod(observer, resourceThreads);
            if (current <= 0) throw std::runtime_error("Inference stopped: critical thermal or memory pressure. Let the device cool or free memory.");
            llama_set_n_threads(context.get(), current, current);
        };
        using Sampler = std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)>;
        Sampler sampler(llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
        if (temperature <= 0) llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
        else {
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(topK));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(topP, 1));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }
        for (int i = 0; i < count; i += batchSize) {
            resources();
            auto batch = llama_batch_get_one(tokens.data() + i, std::min(batchSize, count - i));
            if (llama_decode(context.get(), batch)) throw std::runtime_error("Prompt evaluation failed");
        }
        std::string output;
        // Grow the decode budget in-place. KV/context allocation, cancellation,
        // thermal checks and the request deadline stay unchanged. No replay of
        // the prompt, secondary model or duplicated streamed prefix.
        const int ceiling = autoExpand ? std::max<int>(maxTokens, std::min<int>(1024, contextSize - count)) : maxTokens;
        int outputLimit = maxTokens;
        int generated = 0;
        bool ended = false;
        for (int i = 0; i < outputLimit; ++i) {
            resources();
            auto token = llama_sampler_sample(sampler.get(), context.get(), -1);
            if (llama_vocab_is_eog(vocab, token)) { ended = true; break; }
            std::vector<char> piece(256);
            int length = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
            if (length < 0) { piece.resize(-length); length = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false); }
            if (length < 0) throw std::runtime_error("Token decoding failed");
            output.append(piece.data(), length);
            auto value = array(env, output.substr(0, utf8Prefix(output)));
            if (!value) throw std::runtime_error("Output allocation failed");
            env->CallVoidMethod(observer, onText, value, count, i + 1);
            env->DeleteLocalRef(value);
            check();
            generated = i + 1;
            if (generated == outputLimit && outputLimit < ceiling) outputLimit = std::min(ceiling, outputLimit * 2);
            if (i + 1 < outputLimit) {
                auto batch = llama_batch_get_one(&token, 1);
                if (llama_decode(context.get(), batch)) throw std::runtime_error("Generation failed");
            }
        }
        env->CallVoidMethod(observer, onOutputLimit, static_cast<jboolean>(!ended && generated >= outputLimit), outputLimit);
        const auto perf = llama_perf_context(context.get());
        env->CallVoidMethod(observer, onPerformance, perf.t_p_eval_ms, perf.t_eval_ms, perf.n_p_eval, perf.n_eval);
        check();
        return array(env, output.substr(0, utf8Prefix(output)));
    } catch (const std::exception &e) { fail(env, e); return nullptr; }
}

// Optional small GGUF encoder. It never replaces or unloads the chat model.
static jfloatArray encodeBert(JNIEnv *env, jbyteArray fileBytes, jobjectArray texts, bool embedding) {
    try {
        std::unique_lock<std::mutex> lock(guard, std::try_to_lock);
        if (!lock.owns_lock()) return nullptr;
        initialize();
        const int count = env->GetArrayLength(texts);
        if (embedding ? count != 1 : (count < 2 || count > 9)) return nullptr;
        auto params = llama_model_default_params(); params.n_gpu_layers = 0;
        Model encoder(llama_model_load_from_file(bytes(env, fileBytes).c_str(), params), llama_model_free);
        if (!encoder) return nullptr;
        char architecture[64] = {};
        if (llama_model_meta_val_str(encoder.get(), "general.architecture", architecture, sizeof(architecture)) <= 0 ||
            std::string(architecture).find("bert") == std::string::npos) return nullptr;
        auto cp = llama_context_default_params(); cp.n_ctx = 512; cp.n_batch = 512; cp.n_ubatch = 512;
        cp.n_threads = 2; cp.n_threads_batch = 2; cp.embeddings = true; cp.pooling_type = LLAMA_POOLING_TYPE_UNSPECIFIED;
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(6);
        cp.abort_callback = [](void *value) -> bool {
            return std::chrono::steady_clock::now() > *static_cast<const std::chrono::steady_clock::time_point *>(value);
        };
        cp.abort_callback_data = const_cast<void *>(static_cast<const void *>(&deadline));
        std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(encoder.get(), cp), llama_free);
        if (!ctx) return nullptr;
        const auto *vocab = llama_model_get_vocab(encoder.get());
        const int width = llama_model_n_embd(encoder.get());
        if (width <= 0 || width > 4096) return nullptr;
        std::vector<std::vector<float>> vectors;
        for (int n = 0; n < count; ++n) {
            if (std::chrono::steady_clock::now() > deadline) return nullptr;
            auto value = static_cast<jbyteArray>(env->GetObjectArrayElement(texts, n));
            const std::string text = bytes(env, value); env->DeleteLocalRef(value);
            if (text.size() > 4096) return nullptr;
            std::vector<llama_token> tokens(512);
            const int length = llama_tokenize(vocab, text.c_str(), text.size(), tokens.data(), tokens.size(), true, true);
            if (length <= 0 || length > 512) return nullptr;
            struct Batch { llama_batch value; ~Batch() { llama_batch_free(value); } } batch{llama_batch_init(length, 0, 1)};
            batch.value.n_tokens = length;
            for (int i = 0; i < length; ++i) {
                batch.value.token[i] = tokens[i]; batch.value.pos[i] = i;
                batch.value.n_seq_id[i] = 1; batch.value.seq_id[i][0] = 0; batch.value.logits[i] = true;
            }
            if (auto *memory = llama_get_memory(ctx.get())) llama_memory_clear(memory, true);
            // BERT embeddings use the non-causal DECODE graph in llama.cpp.
            // has_encoder()/llama_encode() describe T5-style encoder-decoder models.
            if (llama_decode(ctx.get(), batch.value) != 0) return nullptr;
            const float *pooled = llama_get_embeddings_seq(ctx.get(), 0);
            if (!pooled) return nullptr;
            std::vector<float> vector(pooled, pooled + width);
            double norm = 0;
            for (float x : vector) { if (!std::isfinite(x)) return nullptr; norm += x * x; }
            if (norm < 1e-12) return nullptr;
            for (float &x : vector) x /= std::sqrt(norm);
            vectors.push_back(std::move(vector));
        }
        std::vector<float> scores(count - 1);
        for (int i = 1; i < count; ++i) for (int j = 0; j < width; ++j) scores[i - 1] += vectors[0][j] * vectors[i][j];
        const auto &output = embedding ? vectors.front() : scores;
        auto result = env->NewFloatArray(output.size());
        if (result) env->SetFloatArrayRegion(result, 0, output.size(), output.data());
        return result;
    } catch (...) { return nullptr; } // Lexical retrieval stays fully usable.
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_betterintelligence_engine_NativeGguf_rankPassages(JNIEnv *env, jobject, jbyteArray fileBytes, jobjectArray texts) {
    return encodeBert(env, fileBytes, texts, false);
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_betterintelligence_engine_NativeGguf_embedText(JNIEnv *env, jobject, jbyteArray fileBytes, jobjectArray texts) {
    return encodeBert(env, fileBytes, texts, true);
}
