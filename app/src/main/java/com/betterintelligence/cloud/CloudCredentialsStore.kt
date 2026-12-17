package com.betterintelligence.cloud

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.core.util.AtomicFile
import com.betterintelligence.grounding.GroundingPolicy
import java.io.File
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores frontier API keys encrypted with Android Keystore AES-256-GCM in [Context.getNoBackupFilesDir],
 * keeping only non-secret model selections and URLs in [SharedPreferences].
 */
internal class CloudCredentialsStore private constructor(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secretFile = File(appContext.noBackupFilesDir, KEY_FILE_NAME)
    private val lock = Any()
    private val cachedKeys = mutableMapOf<CloudProviderId, String>()
    private var loadedFromDisk = false

    private val _state = MutableStateFlow(CloudSettingsState())
    val state: StateFlow<CloudSettingsState> = _state.asStateFlow()

    init {
        synchronized(lock) {
            ensureKeysLoadedLocked()
            _state.value = readStateLocked()
        }
    }

    fun validateBaseUrl(provider: CloudProviderId, rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            require(!provider.requiresCustomUrl) { "Enter a public HTTPS base URL for ${provider.displayName}." }
            return ""
        }
        val parsed = trimmed.toHttpUrlOrNull()
        require(
            parsed != null &&
                GroundingPolicy.publicHttpsUrl(trimmed) &&
                parsed.query == null &&
                parsed.fragment == null &&
                parsed.username.isEmpty() &&
                parsed.password.isEmpty()
        ) {
            "Base URL must be a valid public HTTPS address without query strings or credentials."
        }
        return trimmed
    }

    fun saveProviderConfig(
        provider: CloudProviderId,
        apiKey: String?,
        modelId: String,
        customBaseUrl: String = providerState(provider).customBaseUrl
    ) {
        synchronized(lock) {
            ensureKeysLoadedLocked()
            val normalizedUrl = validateBaseUrl(provider, customBaseUrl)
            val cleanModel = modelId.trim().ifBlank { provider.defaultModel }
            val cleanKey = apiKey?.trim().orEmpty()
            if (cleanKey.isNotEmpty()) {
                require(cleanKey.length >= 6 && '\n' !in cleanKey && '\r' !in cleanKey) {
                    "Enter a valid API key."
                }
                if (cachedKeys[provider] != cleanKey) {
                    invalidatePlanner(provider)
                    removeBackupsLocked(provider)
                }
                cachedKeys[provider] = cleanKey
                persistKeysLocked()
            }
            val previousEndpoint = readProviderStateLocked(provider).effectiveBaseUrl
            val updatedEndpoint = normalizedUrl.ifBlank { provider.defaultBaseUrl }
            val editor = prefs.edit()
            if (previousEndpoint != updatedEndpoint) {
                invalidatePlanner(provider)
                if (provider == CloudProviderId.fromName(prefs.getString(PREF_ACTIVE_PROVIDER, null))) {
                    editor.putString(PREF_ACTIVE_MODE, MODE_LOCAL)
                        .remove(PREF_ACTIVE_PROVIDER)
                        .remove(PREF_ACTIVE_MODEL)
                        .remove(PREF_CONFIRMED_ENDPOINT)
                }
                removeClientAssignmentsForProviderLocked(provider)
            }
            editor.putString(prefModel(provider), cleanModel)
                .putString(prefUrl(provider), normalizedUrl)
                .apply()
            _state.value = readStateLocked()
        }
    }

    fun deleteApiKey(provider: CloudProviderId) {
        synchronized(lock) {
            ensureKeysLoadedLocked()
            invalidatePlanner(provider)
            cachedKeys.remove(provider)
            persistKeysLocked()
            removeClientAssignmentsForProviderLocked(provider)
            val editor = prefs.edit().remove(prefStatus(provider))
            if (prefs.getString(PREF_ACTIVE_MODE, MODE_LOCAL) == MODE_CLOUD &&
                CloudProviderId.fromName(prefs.getString(PREF_ACTIVE_PROVIDER, null)) == provider
            ) {
                editor.putString(PREF_ACTIVE_MODE, MODE_LOCAL)
                    .remove(PREF_ACTIVE_PROVIDER)
                    .remove(PREF_ACTIVE_MODEL)
                    .remove(PREF_CONFIRMED_ENDPOINT)
            }
            editor.apply()
            _state.value = readStateLocked()
        }
    }

    // Keep grants separate from assignments so upgrading never implies consent.
    // A cloud ID includes the provider, exact endpoint and model.
    fun assignRole(role: String, id: String?, allowCloud: Boolean = false) = synchronized(lock) {
        val grant = id?.takeIf { allowCloud && !it.startsWith("local:") }
        prefs.edit().putString("planner.$role", id).putString("plannerApproval.$role", grant).apply()
        _state.value = readStateLocked()
    }

    // Older assignments get one explicit opt-in on first use. Never restore a
    // removed assignment if the user changed settings while the dialog was open.
    fun approveExistingRole(role: String, id: String) = synchronized(lock) {
        val state = _state.value
        if (state.plannerActive && state.plannerAssignments[role] == id) {
            assignRole(role, id, allowCloud = true)
        }
    }

    fun selectPlanner() = synchronized(lock) {
        if (_state.value.plannerAssignments["PLANNER"] == null) return@synchronized
        prefs.edit().putString(PREF_ACTIVE_MODE, "planner")
            .remove(PREF_ACTIVE_PROVIDER).remove(PREF_ACTIVE_MODEL).remove(PREF_CONFIRMED_ENDPOINT).apply()
        _state.value = readStateLocked()
    }

    fun saveCreationModels(ids: Set<String>, expectedKey: String) = synchronized(lock) {
        if (cachedKeys[CloudProviderId.XAI] != expectedKey) return@synchronized
        prefs.edit().putStringSet("creationModels", ids).apply()
        _state.value = readStateLocked()
    }

    fun plannerKey(
        role: String, id: String, provider: CloudProviderId, endpoint: String,
        confirmedCreation: Boolean = false
    ): String? = synchronized(lock) {
        val state = _state.value
        cachedKeys[provider]?.takeIf { state.plannerActive && state.plannerAssignments[role] == id &&
            (if (role == "DRAW" || role == "FILM") confirmedCreation else state.plannerApprovals[role] == id) &&
            id.startsWith("${provider.name}:${endpoint.length}:$endpoint:") &&
            state.providerState(provider).effectiveBaseUrl == endpoint }
    }

    private fun invalidatePlanner(provider: CloudProviderId) {
        val editor = prefs.edit().remove(prefFetched(provider))
        if (provider == CloudProviderId.XAI) editor.remove("creationModels")
        _state.value.plannerAssignments.forEach { (role, id) ->
            if (id.startsWith("${provider.name}:")) editor.remove("planner.$role").remove("plannerApproval.$role")
        }
        editor.apply()
    }

    fun selectLocal() {
        synchronized(lock) {
            prefs.edit()
                .putString(PREF_ACTIVE_MODE, MODE_LOCAL)
                .remove(PREF_ACTIVE_PROVIDER)
                .remove(PREF_ACTIVE_MODEL)
                .remove(PREF_CONFIRMED_ENDPOINT)
                .apply()
            _state.value = readStateLocked()
        }
    }

    fun selectCloud(provider: CloudProviderId, modelId: String?, confirmedEndpoint: String) {
        synchronized(lock) {
            ensureKeysLoadedLocked()
            val key = cachedKeys[provider]
            check(!key.isNullOrBlank()) { "Add an API key for ${provider.displayName} first." }
            val currentState = readProviderStateLocked(provider)
            val chosenModel = modelId?.trim()?.takeIf { it.isNotBlank() }
                ?: currentState.selectedModel.ifBlank { provider.defaultModel }
            check(chosenModel.isNotBlank()) { "Choose or enter a model ID for ${provider.displayName}." }
            check(currentState.effectiveBaseUrl.isNotBlank()) { "Configure a public HTTPS endpoint for ${provider.displayName} first." }
            // A changed endpoint or restored legacy selection must not receive chat data
            // until the user explicitly confirms the new destination.
            check(currentState.effectiveBaseUrl == confirmedEndpoint) {
                "The cloud endpoint changed. Review and confirm it again."
            }
            prefs.edit()
                .putString(PREF_ACTIVE_MODE, MODE_CLOUD)
                .putString(PREF_CONFIRMED_ENDPOINT, confirmedEndpoint)
                .putString(PREF_ACTIVE_PROVIDER, provider.name)
                .putString(PREF_ACTIVE_MODEL, chosenModel)
                .putString(prefModel(provider), chosenModel)
                .apply()
            _state.value = readStateLocked()
        }
    }

    fun setSelectedModel(provider: CloudProviderId, modelId: String) {
        synchronized(lock) {
            ensureKeysLoadedLocked()
            val cleanModel = modelId.trim()
            require(cleanModel.isNotEmpty()) { "Enter a model ID." }
            val editor = prefs.edit().putString(prefModel(provider), cleanModel)
            if (prefs.getString(PREF_ACTIVE_MODE, MODE_LOCAL) == MODE_CLOUD &&
                CloudProviderId.fromName(prefs.getString(PREF_ACTIVE_PROVIDER, null)) == provider
            ) {
                editor.putString(PREF_ACTIVE_MODEL, cleanModel)
            }
            editor.apply()
            _state.value = readStateLocked()
        }
    }

    fun setCloudWebSearchDefault(enabled: Boolean) {
        synchronized(lock) {
            prefs.edit().putBoolean(PREF_WEB_SEARCH_DEFAULT, enabled).apply()
            _state.value = readStateLocked()
        }
    }

    fun assignClientCloud(packageName: String, provider: CloudProviderId, confirmedEndpoint: String) {
        synchronized(lock) {
            ensureKeysLoadedLocked()
            val cleanPkg = packageName.trim()
            require(cleanPkg.isNotBlank()) { "Package name is required." }
            val key = cachedKeys[provider]
            check(!key.isNullOrBlank()) { "Add an API key for ${provider.displayName} first." }
            val currentState = readProviderStateLocked(provider)
            check(currentState.selectedModel.isNotBlank()) { "Choose or enter a model ID for ${provider.displayName}." }
            check(currentState.effectiveBaseUrl.isNotBlank()) { "Configure a public HTTPS endpoint for ${provider.displayName} first." }
            check(currentState.effectiveBaseUrl == confirmedEndpoint) {
                "The cloud endpoint changed. Review and confirm it again."
            }
            val assignments = readClientAssignmentsMapLocked()
            assignments[cleanPkg] = provider to confirmedEndpoint
            writeClientAssignmentsMapLocked(assignments)
            _state.value = readStateLocked()
        }
    }

    private fun backupKey(pkg: String) = "client_backup.$pkg"

    private fun readBackupsLocked(providers: Map<CloudProviderId, CloudProviderState>) = buildMap {
        for ((key, value) in prefs.all) {
            if (!key.startsWith("client_backup.")) continue
            val entry = try { JSONObject(value as? String ?: continue) } catch (_: org.json.JSONException) { continue }
            val provider = CloudProviderId.fromName(entry.optString("provider")) ?: continue
            val state = providers[provider] ?: continue
            val model = entry.optString("model")
            if (state.configured && model.isNotBlank() && state.effectiveBaseUrl == entry.optString("endpoint")) {
                put(key.removePrefix("client_backup."), ActiveModelSelection.Cloud(provider, model))
            }
        }
    }

    private fun removeBackupsLocked(provider: CloudProviderId) {
        val editor = prefs.edit()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith("client_backup.") && value is String) {
                val name = try { JSONObject(value).optString("provider") } catch (_: org.json.JSONException) { "" }
                if (name == provider.name || name.isBlank()) editor.remove(key)
            }
        }
        editor.apply()
    }

    fun assignClientBackup(pkg: String, provider: CloudProviderId, model: String, endpoint: String) {
        synchronized(lock) {
            ensureKeysLoadedLocked()
            val state = readProviderStateLocked(provider)
            require(pkg.isNotBlank() && state.configured && endpoint == state.effectiveBaseUrl &&
                (model == state.selectedModel || model in state.fetchedModels) &&
                com.betterintelligence.chat.PlannerCatalog.supports(provider, model, com.betterintelligence.chat.Role.WRITE)) {
                "Model settings changed. Please review the backup again."
            }
            require(_state.value.assignedCloudFor(pkg) != (state to model)) { "Choose a different backup model." }
            val entry = JSONObject().put("provider", provider.name).put("endpoint", endpoint).put("model", model)
            prefs.edit().putString(backupKey(pkg), entry.toString()).apply()
            _state.value = readStateLocked()
        }
    }

    fun clearClientBackup(pkg: String) = synchronized(lock) {
        prefs.edit().remove(backupKey(pkg)).apply()
        _state.value = readStateLocked()
    }

    fun clearClientCloudAssignment(packageName: String, includeBackup: Boolean = true) {
        synchronized(lock) {
            val cleanPkg = packageName.trim()
            val assignments = readClientAssignmentsMapLocked()
            if (includeBackup) clearClientBackup(cleanPkg)
            if (assignments.remove(cleanPkg) != null) {
                writeClientAssignmentsMapLocked(assignments)
                _state.value = readStateLocked()
            }
        }
    }

    fun clientCloudConfig(packageName: String, backup: Boolean = false): Triple<CloudProviderState, String, String>? = synchronized(lock) {
        ensureKeysLoadedLocked()
        val (providerState, modelId) = (if (backup) _state.value.backupCloudFor(packageName) else _state.value.assignedCloudFor(packageName)) ?: return null
        val key = cachedKeys[providerState.provider]?.takeIf { it.isNotBlank() } ?: return null
        Triple(providerState, modelId, key)
    }

    fun updateFetchedModels(provider: CloudProviderId, models: List<String>) {
        synchronized(lock) {
            val clean = models.map { it.trim() }.filter { it.isNotBlank() }.distinct().take(120)
            prefs.edit().putString(prefFetched(provider), JSONArray(clean).toString()).apply()
            _state.value = readStateLocked()
        }
    }

    fun setProviderStatus(provider: CloudProviderId, status: String) {
        synchronized(lock) {
            prefs.edit().putString(prefStatus(provider), status.take(200)).apply()
            _state.value = readStateLocked()
        }
    }

    fun getApiKey(provider: CloudProviderId): String? = synchronized(lock) {
        ensureKeysLoadedLocked()
        cachedKeys[provider]
    }

    fun activeCloudConfig(): Triple<CloudProviderState, String, String>? = synchronized(lock) {
        ensureKeysLoadedLocked()
        val (providerState, modelId) = _state.value.activeCloudOrNull() ?: return null
        val key = cachedKeys[providerState.provider]?.takeIf { it.isNotBlank() } ?: return null
        Triple(providerState, modelId, key)
    }

    fun clearAll() {
        synchronized(lock) {
            cachedKeys.clear()
            loadedFromDisk = true
            runCatching { AtomicFile(secretFile).delete() }
            prefs.edit().clear().apply()
            _state.value = readStateLocked()
        }
    }

    private fun providerState(provider: CloudProviderId): CloudProviderState =
        _state.value.providerState(provider)

    private fun ensureKeysLoadedLocked() {
        if (loadedFromDisk) return
        cachedKeys.clear()
        if (secretFile.exists()) {
            runCatching {
                val raw = AtomicFile(secretFile).readFully()
                val jsonText = decrypt(raw)
                val root = JSONObject(jsonText)
                val keys = root.optJSONObject("keys") ?: JSONObject()
                CloudProviderId.entries.forEach { provider ->
                    val value = keys.optString(provider.name).trim()
                    if (value.isNotEmpty()) cachedKeys[provider] = value
                }
            }
        }
        loadedFromDisk = true
    }

    private fun persistKeysLocked() {
        val root = JSONObject()
        val keys = JSONObject()
        cachedKeys.forEach { (provider, key) -> keys.put(provider.name, key) }
        root.put("keys", keys)
        val encrypted = encrypt(root.toString().toByteArray(Charsets.UTF_8))
        secretFile.parentFile?.mkdirs()
        val atomic = AtomicFile(secretFile)
        val stream = atomic.startWrite()
        try {
            stream.write(encrypted)
            atomic.finishWrite(stream)
        } catch (t: Throwable) {
            atomic.failWrite(stream)
            throw t
        }
    }

    private fun readProviderStateLocked(provider: CloudProviderId): CloudProviderState {
        val fetchedJson = prefs.getString(prefFetched(provider), null)
        val fetched = runCatching {
            val arr = JSONArray(fetchedJson ?: "[]")
            (0 until arr.length()).mapNotNull {
                arr.optString(it).trim().takeIf { s -> s.isNotBlank() && s !in provider.retiredModels }
            }
        }.getOrDefault(emptyList())
        val storedModel = prefs.getString(prefModel(provider), null)?.trim()?.takeIf { it.isNotBlank() }
        val selectedModel = if (storedModel != null) {
            val migrated = provider.migrateModelId(storedModel)
            if (migrated != storedModel) {
                val editor = prefs.edit().putString(prefModel(provider), migrated)
                if (prefs.getString(PREF_ACTIVE_PROVIDER, null).equals(provider.name, ignoreCase = true) &&
                    prefs.getString(PREF_ACTIVE_MODEL, null)?.trim() == storedModel
                ) {
                    editor.putString(PREF_ACTIVE_MODEL, migrated)
                }
                editor.apply()
            }
            migrated
        } else {
            provider.defaultModel
        }
        return CloudProviderState(
            provider = provider,
            hasApiKey = !cachedKeys[provider].isNullOrBlank(),
            selectedModel = selectedModel,
            customBaseUrl = prefs.getString(prefUrl(provider), "").orEmpty(),
            fetchedModels = fetched,
            lastStatus = prefs.getString(prefStatus(provider), "").orEmpty()
        )
    }

    private fun readStateLocked(): CloudSettingsState {
        val providers = CloudProviderId.entries.associateWith { readProviderStateLocked(it) }
        val mode = prefs.getString(PREF_ACTIVE_MODE, MODE_LOCAL)
        val provider = CloudProviderId.fromName(prefs.getString(PREF_ACTIVE_PROVIDER, null))
        val activeModel = prefs.getString(PREF_ACTIVE_MODEL, "").orEmpty()
        val activeSelection = if (mode == MODE_CLOUD && provider != null) {
            val pState = providers[provider]
            val resolvedModel = provider.migrateModelId(activeModel.ifBlank { pState?.selectedModel.orEmpty() })
            if (pState != null && pState.hasApiKey && resolvedModel.isNotBlank() && pState.effectiveBaseUrl.isNotBlank() &&
                pState.effectiveBaseUrl == prefs.getString(PREF_CONFIRMED_ENDPOINT, null)) {
                ActiveModelSelection.Cloud(provider, resolvedModel)
            } else {
                ActiveModelSelection.Local
            }
        } else {
            ActiveModelSelection.Local
        }
        val rawAssignments = readClientAssignmentsMapLocked()
        val validAssignments = LinkedHashMap<String, ClientCloudAssignment>()
        val validRaw = LinkedHashMap<String, Pair<CloudProviderId, String>>()
        rawAssignments.forEach { (pkg, pair) ->
            val (assignedProvider, endpoint) = pair
            val pState = providers[assignedProvider]
            if (pState != null && pState.hasApiKey && pState.selectedModel.isNotBlank() &&
                pState.effectiveBaseUrl.isNotBlank() && pState.effectiveBaseUrl == endpoint
            ) {
                validAssignments[pkg] = ClientCloudAssignment(pkg, assignedProvider, endpoint)
                validRaw[pkg] = pair
            }
        }
        if (validRaw.size != rawAssignments.size) {
            writeClientAssignmentsMapLocked(validRaw)
        }
        return CloudSettingsState(
            activeSelection = activeSelection,
            providers = providers,
            cloudWebSearchDefault = prefs.getBoolean(PREF_WEB_SEARCH_DEFAULT, false),
            plannerActive = mode == "planner",
            plannerAssignments = prefs.all.filterKeys { it.startsWith("planner.") }
                .mapKeys { it.key.removePrefix("planner.") }.mapValues { it.value.toString() },
            plannerApprovals = prefs.all.filterKeys { it.startsWith("plannerApproval.") }
                .mapKeys { it.key.removePrefix("plannerApproval.") }.mapValues { it.value.toString() },
            creationModels = prefs.getStringSet("creationModels", null).orEmpty().toSet(),
            clientBackups = readBackupsLocked(providers),
            clientAssignments = validAssignments
        )
    }

    private fun readClientAssignmentsMapLocked(): MutableMap<String, Pair<CloudProviderId, String>> {
        val raw = prefs.getString(PREF_CLIENT_ASSIGNMENTS, null) ?: return LinkedHashMap()
        val map = LinkedHashMap<String, Pair<CloudProviderId, String>>()
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val pkg = keys.next().trim()
                val entry = obj.optJSONObject(pkg) ?: continue
                val provider = CloudProviderId.fromName(entry.optString("provider")) ?: continue
                val endpoint = entry.optString("endpoint").trim()
                if (pkg.isNotBlank() && endpoint.isNotBlank()) {
                    map[pkg] = provider to endpoint
                }
            }
        }
        return map
    }

    private fun writeClientAssignmentsMapLocked(map: Map<String, Pair<CloudProviderId, String>>) {
        val root = JSONObject()
        map.forEach { (pkg, pair) ->
            root.put(
                pkg,
                JSONObject()
                    .put("provider", pair.first.name)
                    .put("endpoint", pair.second)
            )
        }
        prefs.edit().putString(PREF_CLIENT_ASSIGNMENTS, root.toString()).apply()
    }

    private fun removeClientAssignmentsForProviderLocked(provider: CloudProviderId) {
        removeBackupsLocked(provider)
        val assignments = readClientAssignmentsMapLocked()
        val updated = assignments.filterValues { it.first != provider }
        if (updated.size != assignments.size) {
            writeClientAssignmentsMapLocked(updated)
        }
    }

    private fun getOrCreateCipherKey(): SecretKey {
        return try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey) ?: run {
                val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                val spec = KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                generator.init(spec)
                generator.generateKey()
            }
        } catch (t: Exception) {
            if (!isRobolectricRuntime()) throw t
            robolectricTestKey(appContext)
        }
    }

    private fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateCipherKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(2 + iv.size + encrypted.size)
            .put(BLOB_VERSION)
            .put(iv.size.toByte())
            .put(iv)
            .put(encrypted)
            .array()
    }

    private fun decrypt(payload: ByteArray): String {
        require(payload.size >= 15 && payload[0] == BLOB_VERSION) { "Corrupt credentials store." }
        val ivLen = payload[1].toInt() and 0xFF
        require(ivLen in 12..32 && payload.size > 2 + ivLen) { "Invalid IV length." }
        val iv = payload.copyOfRange(2, 2 + ivLen)
        val ciphertext = payload.copyOfRange(2 + ivLen, payload.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateCipherKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }

    private fun prefModel(p: CloudProviderId) = "model_${p.name}"
    private fun prefUrl(p: CloudProviderId) = "url_${p.name}"
    private fun prefFetched(p: CloudProviderId) = "fetched_${p.name}"
    private fun prefStatus(p: CloudProviderId) = "status_${p.name}"

    companion object {
        private const val PREFS_NAME = "bi_cloud_settings"
        private const val KEY_FILE_NAME = "cloud_credentials_v1.bin"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEYSTORE_ALIAS = "bi_cloud_api_keys_v1"
        private const val AES_GCM_TRANSFORM = "AES/GCM/NoPadding"
        private const val BLOB_VERSION: Byte = 1
        private const val MODE_LOCAL = "LOCAL"
        private const val MODE_CLOUD = "CLOUD"
        private const val PREF_ACTIVE_MODE = "active_mode"
        private const val PREF_ACTIVE_PROVIDER = "active_provider"
        private const val PREF_ACTIVE_MODEL = "active_model"
        private const val PREF_WEB_SEARCH_DEFAULT = "cloud_web_search_opt_in_v2"
        private const val PREF_CONFIRMED_ENDPOINT = "confirmed_chat_endpoint_v2"
        private const val PREF_CLIENT_ASSIGNMENTS = "client_cloud_assignments_v1"

        @Volatile
        private var instance: CloudCredentialsStore? = null
        @Volatile
        private var instanceAppContext: Context? = null

        fun get(context: Context): CloudCredentialsStore {
            val app = context.applicationContext ?: context
            val existing = instance
            if (existing != null && instanceAppContext === app) return existing
            return synchronized(this) {
                val doubleCheck = instance
                if (doubleCheck != null && instanceAppContext === app) {
                    doubleCheck
                } else {
                    CloudCredentialsStore(app).also {
                        instance = it
                        instanceAppContext = app
                    }
                }
            }
        }

        private fun isRobolectricRuntime(): Boolean =
            "robolectric".equals(Build.FINGERPRINT, ignoreCase = true)

        private fun robolectricTestKey(appContext: Context): SecretKey {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("bi-robolectric-test-keystore:${appContext.packageName}".toByteArray())
            return SecretKeySpec(digest, "AES")
        }
    }
}
