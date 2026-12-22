package com.solson.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import com.solson.core.model.InferenceSettings
import com.solson.core.model.KvCacheType
import com.solson.core.model.ModelId
import com.solson.core.model.VerifiedModelCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val Context.solsonSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "solson_settings"
)

/**
 * Application settings safe for UI observation.
 * Raw API secrets are intentionally omitted; only [braveSearchConfigured] is surfaced.
 */
data class AppSettings(
    val visualSystem: AppVisualSystem = AppVisualSystem.FIBER,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.EN,
    val inference: InferenceSettings = InferenceSettings(),
    val webSearchEnabled: Boolean = false,
    val braveSearchConfigured: Boolean = false,
    val offlineOnlyMode: Boolean = false
)

object SettingsPreferencesMapper {
    val KEY_VISUAL_SYSTEM = stringPreferencesKey("visual_system")
    val KEY_THEME = stringPreferencesKey("theme_mode")
    val KEY_LANGUAGE = stringPreferencesKey("app_language")
    val KEY_ACTIVE_MODEL = stringPreferencesKey("active_model_id")
    val KEY_THREADS = intPreferencesKey("n_threads")
    val KEY_THREADS_BATCH = intPreferencesKey("n_threads_batch")
    val KEY_CONTEXT = intPreferencesKey("n_context")
    val KEY_BATCH = intPreferencesKey("n_batch")
    val KEY_UBATCH = intPreferencesKey("n_ubatch")
    val KEY_MAX_TOKENS = intPreferencesKey("max_tokens")
    val KEY_TEMPERATURE = floatPreferencesKey("temperature")
    val KEY_TOP_P = floatPreferencesKey("top_p")
    val KEY_TOP_K = intPreferencesKey("top_k")
    val KEY_REPEAT_PENALTY = floatPreferencesKey("repeat_penalty")
    val KEY_KV_CACHE_TYPE = stringPreferencesKey("kv_cache_type")
    val KEY_PREFIX_CACHE = booleanPreferencesKey("enable_prefix_cache")
    val KEY_ENABLE_THINKING = booleanPreferencesKey("enable_thinking")
    val KEY_INCLUDE_MEMORY = booleanPreferencesKey("include_memory")
    val KEY_AUTO_MEMORY = booleanPreferencesKey("auto_memory_enabled")
    val KEY_WEB_SEARCH_ENABLED = booleanPreferencesKey("web_search_enabled")
    val KEY_BRAVE_API_KEY = stringPreferencesKey("brave_api_key")
    val KEY_OFFLINE_ONLY = booleanPreferencesKey("offline_only_mode")

    /**
     * Resolves initial visual system for startup migration without overwriting
     * any explicit user preference or corrupt/unknown stored value.
     */
    fun resolveStartupVisualSystem(
        prefs: Preferences,
        hasPriorDatabase: Boolean
    ): Pair<AppVisualSystem, Boolean> {
        val hasStoredKey = prefs.contains(KEY_VISUAL_SYSTEM)
        if (hasStoredKey) {
            val resolved = AppVisualSystem.fromWireOrNull(prefs[KEY_VISUAL_SYSTEM])
                ?: AppVisualSystem.FIBER
            return resolved to false
        }
        val isExistingInstall = prefs.asMap().isNotEmpty() || hasPriorDatabase
        val target = if (isExistingInstall) AppVisualSystem.CLASSIC else AppVisualSystem.FIBER
        return target to true
    }

    fun fromPreferences(prefs: Preferences): AppSettings {
        val activeModel = VerifiedModelCatalog.byWireId(prefs[KEY_ACTIVE_MODEL]).id
        val nCtx = (prefs[KEY_CONTEXT] ?: 1024).coerceIn(256, 4096)
        val nBatch = (prefs[KEY_BATCH] ?: 256).coerceIn(32, minOf(512, nCtx))
        val nUbatch = (prefs[KEY_UBATCH] ?: minOf(128, nBatch)).coerceIn(32, nBatch)
        val nThreads = (prefs[KEY_THREADS] ?: 4).coerceIn(1, 8)
        val nThreadsBatch = (prefs[KEY_THREADS_BATCH] ?: nThreads).coerceIn(1, 8)
        return AppSettings(
            visualSystem = AppVisualSystem.fromWire(prefs[KEY_VISUAL_SYSTEM]),
            themeMode = AppThemeMode.fromWire(prefs[KEY_THEME]),
            language = AppLanguage.fromTag(prefs[KEY_LANGUAGE]),
            inference = InferenceSettings(
                activeModelId = activeModel,
                nThreads = nThreads,
                nThreadsBatch = nThreadsBatch,
                nContext = nCtx,
                nBatch = nBatch,
                nUbatch = nUbatch,
                maxTokens = (prefs[KEY_MAX_TOKENS] ?: 512).coerceIn(64, 2048),
                temperature = (prefs[KEY_TEMPERATURE] ?: 0.6f).coerceIn(0.0f, 1.5f),
                topP = (prefs[KEY_TOP_P] ?: 0.95f).coerceIn(0.1f, 1.0f),
                topK = (prefs[KEY_TOP_K] ?: 40).coerceIn(1, 100),
                repeatPenalty = (prefs[KEY_REPEAT_PENALTY] ?: 1.1f).coerceIn(1.0f, 1.5f),
                kvCacheType = KvCacheType.fromWire(prefs[KEY_KV_CACHE_TYPE]),
                enablePrefixCache = prefs[KEY_PREFIX_CACHE] ?: true,
                enableThinking = prefs[KEY_ENABLE_THINKING] ?: false,
                includeMemoryInPrompt = prefs[KEY_INCLUDE_MEMORY] ?: true,
                autoMemoryEnabled = prefs[KEY_AUTO_MEMORY] ?: true
            ),
            webSearchEnabled = prefs[KEY_WEB_SEARCH_ENABLED] ?: false,
            braveSearchConfigured = SecretEnvelopeCodec.isConfigured(prefs[KEY_BRAVE_API_KEY]),
            offlineOnlyMode = prefs[KEY_OFFLINE_ONLY] ?: false
        )
    }
}

class SettingsRepository(
    private val context: Context,
    private val credentialCipher: CredentialCipher = AndroidKeystoreCredentialCipher()
) {
    val settings: Flow<AppSettings> = context.solsonSettingsDataStore.data.map { prefs ->
        SettingsPreferencesMapper.fromPreferences(prefs)
    }

    private val initMutex = Mutex()
    private val secretMigrationMutex = Mutex()

    /**
     * Atomically resolves and persists [KEY_VISUAL_SYSTEM] once on first startup.
     * Call BEFORE any [SolSonDatabase.getInstance] or other preference edits so a
     * clean install that updates theme_mode first cannot be misclassified later.
     */
    suspend fun ensureVisualSystemInitialized(databaseFileName: String = "solson_private.db"): AppVisualSystem {
        var resolved = AppVisualSystem.FIBER
        initMutex.withLock {
            context.solsonSettingsDataStore.edit { prefs ->
                val hasPriorDatabase = context.getDatabasePath(databaseFileName).exists()
                val (target, shouldPersist) = SettingsPreferencesMapper.resolveStartupVisualSystem(
                    prefs = prefs,
                    hasPriorDatabase = hasPriorDatabase
                )
                resolved = target
                if (shouldPersist) {
                    prefs[SettingsPreferencesMapper.KEY_VISUAL_SYSTEM] = target.wireValue
                }
            }
        }
        return resolved
    }

    /**
     * Non-destructively migrates any legacy plaintext Brave API key to an
     * Android Keystore AES-256-GCM envelope. If encryption fails on a specific device,
     * the existing credential is left intact rather than deleted or overwritten.
     */
    suspend fun migrateLegacySecretsIfNeeded() {
        secretMigrationMutex.withLock {
            context.solsonSettingsDataStore.edit { prefs ->
                val stored = prefs[SettingsPreferencesMapper.KEY_BRAVE_API_KEY].orEmpty()
                if (stored.isNotBlank() && !SecretEnvelopeCodec.isEncryptedEnvelope(stored)) {
                    val encrypted = credentialCipher.encrypt(stored.trim())
                    if (!encrypted.isNullOrBlank()) {
                        prefs[SettingsPreferencesMapper.KEY_BRAVE_API_KEY] = encrypted
                    }
                }
            }
        }
    }

    /**
     * Internal on-demand secret resolver strictly for network search calls.
     * Never expose the returned value through Compose/UI StateFlow, logs, or errors.
     */
    suspend fun resolveBraveSearchApiKey(): String {
        val prefs = context.solsonSettingsDataStore.data.first()
        val stored = prefs[SettingsPreferencesMapper.KEY_BRAVE_API_KEY].orEmpty()
        if (stored.isBlank()) return ""
        val plaintext = credentialCipher.decrypt(stored).orEmpty()
        if (plaintext.isNotBlank() && !SecretEnvelopeCodec.isEncryptedEnvelope(stored)) {
            migrateLegacySecretsIfNeeded()
        }
        return plaintext
    }

    suspend fun setVisualSystem(system: AppVisualSystem) {
        context.solsonSettingsDataStore.edit {
            it[SettingsPreferencesMapper.KEY_VISUAL_SYSTEM] = system.wireValue
        }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.solsonSettingsDataStore.edit { it[SettingsPreferencesMapper.KEY_THEME] = mode.wireValue }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.solsonSettingsDataStore.edit { it[SettingsPreferencesMapper.KEY_LANGUAGE] = language.tag }
    }

    suspend fun setActiveModel(modelId: ModelId) {
        context.solsonSettingsDataStore.edit { it[SettingsPreferencesMapper.KEY_ACTIVE_MODEL] = modelId.wireId }
    }

    suspend fun updateInferenceSettings(transform: (InferenceSettings) -> InferenceSettings) {
        context.solsonSettingsDataStore.edit { prefs ->
            val current = SettingsPreferencesMapper.fromPreferences(prefs).inference
            val updated = transform(current)
            prefs[SettingsPreferencesMapper.KEY_ACTIVE_MODEL] = updated.activeModelId.wireId
            prefs[SettingsPreferencesMapper.KEY_THREADS] = updated.nThreads.coerceIn(1, 8)
            prefs[SettingsPreferencesMapper.KEY_THREADS_BATCH] = updated.nThreadsBatch.coerceIn(1, 8)
            val safeCtx = updated.nContext.coerceIn(256, 4096)
            prefs[SettingsPreferencesMapper.KEY_CONTEXT] = safeCtx
            val safeBatch = updated.nBatch.coerceIn(32, minOf(512, safeCtx))
            prefs[SettingsPreferencesMapper.KEY_BATCH] = safeBatch
            prefs[SettingsPreferencesMapper.KEY_UBATCH] = updated.nUbatch.coerceIn(32, safeBatch)
            prefs[SettingsPreferencesMapper.KEY_MAX_TOKENS] = updated.maxTokens.coerceIn(64, 2048)
            prefs[SettingsPreferencesMapper.KEY_TEMPERATURE] = updated.temperature.coerceIn(0.0f, 1.5f)
            prefs[SettingsPreferencesMapper.KEY_TOP_P] = updated.topP.coerceIn(0.1f, 1.0f)
            prefs[SettingsPreferencesMapper.KEY_TOP_K] = updated.topK.coerceIn(1, 100)
            prefs[SettingsPreferencesMapper.KEY_REPEAT_PENALTY] = updated.repeatPenalty.coerceIn(1.0f, 1.5f)
            prefs[SettingsPreferencesMapper.KEY_KV_CACHE_TYPE] = updated.kvCacheType.wireValue
            prefs[SettingsPreferencesMapper.KEY_PREFIX_CACHE] = updated.enablePrefixCache
            prefs[SettingsPreferencesMapper.KEY_ENABLE_THINKING] = updated.enableThinking
            prefs[SettingsPreferencesMapper.KEY_INCLUDE_MEMORY] = updated.includeMemoryInPrompt
            prefs[SettingsPreferencesMapper.KEY_AUTO_MEMORY] = updated.autoMemoryEnabled
        }
    }

    suspend fun applyRmx3834SafePreset() {
        updateInferenceSettings { current ->
            current.copy(
                nThreads = 4,
                nThreadsBatch = 4,
                nContext = 1024,
                nBatch = 256,
                nUbatch = 128,
                maxTokens = 512,
                temperature = 0.6f,
                topP = 0.95f,
                topK = 40,
                repeatPenalty = 1.1f,
                kvCacheType = KvCacheType.Q8_0,
                enablePrefixCache = true,
                enableThinking = false
            )
        }
    }

    suspend fun setWebSearchEnabled(enabled: Boolean) {
        context.solsonSettingsDataStore.edit { it[SettingsPreferencesMapper.KEY_WEB_SEARCH_ENABLED] = enabled }
    }

    suspend fun setOfflineOnlyMode(enabled: Boolean) {
        context.solsonSettingsDataStore.edit { prefs ->
            prefs[SettingsPreferencesMapper.KEY_OFFLINE_ONLY] = enabled
            if (enabled) {
                prefs[SettingsPreferencesMapper.KEY_WEB_SEARCH_ENABLED] = false
            }
        }
    }

    suspend fun setBraveSearchApiKey(apiKey: String): Boolean {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            context.solsonSettingsDataStore.edit { prefs ->
                prefs.remove(SettingsPreferencesMapper.KEY_BRAVE_API_KEY)
            }
            return true
        }
        // Require Android Keystore AES-256-GCM envelope; never silently persist plaintext credentials.
        val stored = credentialCipher.encrypt(trimmed) ?: return false
        context.solsonSettingsDataStore.edit { prefs ->
            prefs[SettingsPreferencesMapper.KEY_BRAVE_API_KEY] = stored
        }
        return true
    }

    suspend fun setAutoMemoryEnabled(enabled: Boolean) {
        context.solsonSettingsDataStore.edit { it[SettingsPreferencesMapper.KEY_AUTO_MEMORY] = enabled }
    }

    /** Clears optional user secrets/toggles while keeping the chosen visual experience intact. */
    suspend fun clearPrivacyDataSettings() {
        context.solsonSettingsDataStore.edit { prefs ->
            prefs.remove(SettingsPreferencesMapper.KEY_BRAVE_API_KEY)
            prefs[SettingsPreferencesMapper.KEY_WEB_SEARCH_ENABLED] = false
        }
    }
}
