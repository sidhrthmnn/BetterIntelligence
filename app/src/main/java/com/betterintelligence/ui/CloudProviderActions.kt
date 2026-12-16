package com.betterintelligence.ui

import com.betterintelligence.cloud.CloudProviderId
import com.betterintelligence.data.AiCoreRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class CloudProviderActions(
    private val repository: AiCoreRepository,
    private val viewModelScope: CoroutineScope,
    private val _cloudBusyProvider: MutableStateFlow<CloudProviderId?>,
    private val _userMessage: MutableStateFlow<String?>
) {
    fun connectCloudProvider(
        provider: CloudProviderId,
        apiKeyOverride: String?,
        modelId: String,
        customBaseUrl: String
    ) {
        if (_cloudBusyProvider.value != null) return
        viewModelScope.launch {
            _cloudBusyProvider.value = provider
            try {
                repository.cloudStore.saveProviderConfig(provider, apiKeyOverride, modelId, customBaseUrl)
                val state = repository.cloudStore.state.value.providerState(provider)
                val key = apiKeyOverride?.trim()?.takeIf { it.isNotBlank() }
                    ?: repository.cloudStore.getApiKey(provider)
                    ?: throw IllegalStateException("Enter an API key first.")
                val base = repository.cloudStore.validateBaseUrl(provider, customBaseUrl)
                    .ifBlank { provider.defaultBaseUrl }
                if (!provider.supportsFetchModels) {
                    val msg = "Saved ${provider.shortName} key · Ready to use."
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                    return@launch
                }
                val fetchedResult = runCatching { repository.cloudClient.fetchModels(provider, base, key) }
                fetchedResult.onSuccess { fetched ->
                    repository.cloudStore.updateFetchedModels(provider, fetched)
                    val chosen = modelId.trim().takeIf { it.isNotBlank() }
                        ?: fetched.firstOrNull()
                        ?: state.selectedModel
                    if (chosen != state.selectedModel && chosen.isNotBlank()) {
                        repository.cloudStore.saveProviderConfig(provider, null, chosen, customBaseUrl)
                    }
                    val msg = "Connected · Loaded ${fetched.size} models"
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }.onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    val msg = "Saved, but couldn't load models: ${err.message ?: "Request failed."}"
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Exception) {
                val msg = err.message ?: "Failed to save ${provider.shortName} settings."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } finally {
                _cloudBusyProvider.value = null
            }
        }
    }

    fun testCloudProvider(
        provider: CloudProviderId,
        apiKeyOverride: String?,
        modelId: String,
        customBaseUrl: String
    ) {
        if (_cloudBusyProvider.value != null) return
        viewModelScope.launch {
            _cloudBusyProvider.value = provider
            try {
                if (!apiKeyOverride.isNullOrBlank() || customBaseUrl.isNotBlank() || modelId.isNotBlank()) {
                    repository.cloudStore.saveProviderConfig(provider, apiKeyOverride, modelId, customBaseUrl)
                }
                val state = repository.cloudStore.state.value.providerState(provider)
                val key = apiKeyOverride?.trim()?.takeIf { it.isNotBlank() }
                    ?: repository.cloudStore.getApiKey(provider)
                    ?: throw IllegalStateException("Enter and save an API key first.")
                val chosenModel = modelId.trim().ifBlank { state.selectedModel }
                val base = repository.cloudStore.validateBaseUrl(provider, customBaseUrl)
                    .ifBlank { provider.defaultBaseUrl }
                val result = repository.cloudClient.testConnection(provider, base, key, chosenModel)
                result.onSuccess { msg ->
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }.onFailure { err ->
                    val msg = err.message ?: "Connection test failed."
                    repository.cloudStore.setProviderStatus(provider, msg)
                    _userMessage.value = msg
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Exception) {
                val msg = err.message ?: "Connection test failed."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } finally {
                _cloudBusyProvider.value = null
            }
        }
    }

    fun fetchCloudProviderModels(
        provider: CloudProviderId,
        apiKeyOverride: String?,
        customBaseUrl: String
    ) {
        if (_cloudBusyProvider.value != null) return
        viewModelScope.launch {
            _cloudBusyProvider.value = provider
            try {
                val state = repository.cloudStore.state.value.providerState(provider)
                if (!apiKeyOverride.isNullOrBlank() || customBaseUrl.isNotBlank()) {
                    repository.cloudStore.saveProviderConfig(provider, apiKeyOverride, state.selectedModel, customBaseUrl)
                }
                val key = apiKeyOverride?.trim()?.takeIf { it.isNotBlank() }
                    ?: repository.cloudStore.getApiKey(provider)
                    ?: throw IllegalStateException("Enter an API key first.")
                val base = repository.cloudStore.validateBaseUrl(provider, customBaseUrl)
                    .ifBlank { provider.defaultBaseUrl }
                val fetched = repository.cloudClient.fetchModels(provider, base, key)
                repository.cloudStore.updateFetchedModels(provider, fetched)
                val msg = "Loaded ${fetched.size} models from ${provider.shortName}."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Exception) {
                val msg = err.message ?: "Failed to fetch models."
                repository.cloudStore.setProviderStatus(provider, msg)
                _userMessage.value = msg
            } finally {
                _cloudBusyProvider.value = null
            }
        }
    }
}
