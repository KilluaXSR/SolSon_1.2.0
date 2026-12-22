package com.solson.core.settings

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.solson.core.model.AppLanguage
import com.solson.core.model.AppThemeMode
import com.solson.core.model.AppVisualSystem
import com.solson.core.model.KvCacheType
import com.solson.core.model.ModelId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsMappingTest {

    @Test
    fun `empty preferences yield RMX3834 safe defaults and FIBER visual system`() {
        val settings = SettingsPreferencesMapper.fromPreferences(emptyPreferences())
        assertEquals(AppVisualSystem.FIBER, settings.visualSystem)
        assertEquals(AppThemeMode.SYSTEM, settings.themeMode)
        assertEquals(AppLanguage.EN, settings.language)
        assertEquals(ModelId.N1, settings.inference.activeModelId)
        assertEquals(4, settings.inference.nThreads)
        assertEquals(1024, settings.inference.nContext)
        assertEquals(256, settings.inference.nBatch)
        assertFalse(settings.inference.enableThinking)
    }

    @Test
    fun `out-of-range preferences are clamped safely`() {
        val prefs = mutablePreferencesOf(
            SettingsPreferencesMapper.KEY_THREADS to 99,
            SettingsPreferencesMapper.KEY_CONTEXT to 128,
            SettingsPreferencesMapper.KEY_BATCH to 1024,
            SettingsPreferencesMapper.KEY_ACTIVE_MODEL to ModelId.N2.wireId
        )
        val settings = SettingsPreferencesMapper.fromPreferences(prefs)
        assertEquals(ModelId.N2, settings.inference.activeModelId)
        assertEquals(8, settings.inference.nThreads)
        assertEquals(256, settings.inference.nContext)
        assertEquals(256, settings.inference.nBatch)
    }

    @Test
    fun `startup migration defaults clean install to FIBER and persists`() {
        val (system, shouldPersist) = SettingsPreferencesMapper.resolveStartupVisualSystem(
            prefs = emptyPreferences(),
            hasPriorDatabase = false
        )
        assertEquals(AppVisualSystem.FIBER, system)
        assertTrue(shouldPersist)
    }

    @Test
    fun `startup migration preserves CLASSIC for existing install with prior prefs`() {
        val existingPrefs = mutablePreferencesOf(
            SettingsPreferencesMapper.KEY_THEME to AppThemeMode.DARK.wireValue
        )
        val (system, shouldPersist) = SettingsPreferencesMapper.resolveStartupVisualSystem(
            prefs = existingPrefs,
            hasPriorDatabase = false
        )
        assertEquals(AppVisualSystem.CLASSIC, system)
        assertTrue(shouldPersist)
    }

    @Test
    fun `startup migration preserves CLASSIC for existing install with prior database`() {
        val (system, shouldPersist) = SettingsPreferencesMapper.resolveStartupVisualSystem(
            prefs = emptyPreferences(),
            hasPriorDatabase = true
        )
        assertEquals(AppVisualSystem.CLASSIC, system)
        assertTrue(shouldPersist)
    }

    @Test
    fun `startup migration never overwrites explicit or unknown stored visual system`() {
        val fiberPrefs = mutablePreferencesOf(
            SettingsPreferencesMapper.KEY_VISUAL_SYSTEM to AppVisualSystem.FIBER.wireValue
        )
        val (fiber, persistFiber) = SettingsPreferencesMapper.resolveStartupVisualSystem(
            prefs = fiberPrefs,
            hasPriorDatabase = true
        )
        assertEquals(AppVisualSystem.FIBER, fiber)
        assertFalse(persistFiber)

        val classicPrefs = mutablePreferencesOf(
            SettingsPreferencesMapper.KEY_VISUAL_SYSTEM to AppVisualSystem.CLASSIC.wireValue
        )
        val (classic, persistClassic) = SettingsPreferencesMapper.resolveStartupVisualSystem(
            prefs = classicPrefs,
            hasPriorDatabase = false
        )
        assertEquals(AppVisualSystem.CLASSIC, classic)
        assertFalse(persistClassic)

        val unknownPrefs = mutablePreferencesOf(
            SettingsPreferencesMapper.KEY_VISUAL_SYSTEM to "future_system_v2"
        )
        val (fallback, persistUnknown) = SettingsPreferencesMapper.resolveStartupVisualSystem(
            prefs = unknownPrefs,
            hasPriorDatabase = true
        )
        assertEquals(AppVisualSystem.FIBER, fallback)
        assertFalse(persistUnknown)
    }

    @Test
    fun `secret envelope codec encodes, detects, and decodes iv plus ciphertext`() {
        val iv = ByteArray(SecretEnvelopeCodec.GCM_IV_LENGTH_BYTES) { (it + 1).toByte() }
        val ciphertext = byteArrayOf(10, 20, 30, 40, 50)
        val encoded = SecretEnvelopeCodec.encode(iv, ciphertext)

        assertTrue(SecretEnvelopeCodec.isEncryptedEnvelope(encoded))
        assertFalse(SecretEnvelopeCodec.isEncryptedEnvelope("plain-legacy-key"))
        assertFalse(SecretEnvelopeCodec.isEncryptedEnvelope(""))

        val decoded = SecretEnvelopeCodec.decode(encoded)
        assertTrue(decoded != null)
        assertTrue(iv.contentEquals(decoded!!.first))
        assertTrue(ciphertext.contentEquals(decoded.second))
    }

    @Test
    fun `secret envelope codec rejects wrong iv size and malformed payloads`() {
        assertEquals(null, SecretEnvelopeCodec.decode("plain-text"))
        assertEquals(null, SecretEnvelopeCodec.decode("${SecretEnvelopeCodec.ENVELOPE_PREFIX}!!!not-base64!!!"))
        assertEquals(null, SecretEnvelopeCodec.decode("${SecretEnvelopeCodec.ENVELOPE_PREFIX}AQID")) // shorter than IV + 1 byte
        var threw = false
        try {
            SecretEnvelopeCodec.encode(ByteArray(8), byteArrayOf(1, 2))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `app settings exposes no raw apiKey field and surfaces braveSearchConfigured only`() {
        val fieldNames = AppSettings::class.java.declaredFields.map { it.name }
        assertFalse(fieldNames.any { it.contains("apiKey", ignoreCase = true) })
        assertTrue(fieldNames.contains("braveSearchConfigured"))
        assertFalse(AppSettings().braveSearchConfigured)
    }

    @Test
    fun `advanced inference tuning and offlineOnlyMode default and clamp safely`() {
        val defaults = SettingsPreferencesMapper.fromPreferences(emptyPreferences())
        assertFalse(defaults.offlineOnlyMode)
        assertEquals(4, defaults.inference.nThreadsBatch)
        assertEquals(128, defaults.inference.nUbatch)
        assertEquals(KvCacheType.F16, defaults.inference.kvCacheType)
        assertTrue(defaults.inference.enablePrefixCache)

        val extreme = mutablePreferencesOf(
            SettingsPreferencesMapper.KEY_THREADS_BATCH to 32,
            SettingsPreferencesMapper.KEY_BATCH to 128,
            SettingsPreferencesMapper.KEY_UBATCH to 512,
            SettingsPreferencesMapper.KEY_KV_CACHE_TYPE to "q8_0",
            SettingsPreferencesMapper.KEY_PREFIX_CACHE to false,
            SettingsPreferencesMapper.KEY_OFFLINE_ONLY to true
        )
        val clamped = SettingsPreferencesMapper.fromPreferences(extreme)
        assertEquals(8, clamped.inference.nThreadsBatch)
        assertEquals(128, clamped.inference.nBatch)
        assertEquals(128, clamped.inference.nUbatch)
        assertEquals(KvCacheType.Q8_0, clamped.inference.kvCacheType)
        assertFalse(clamped.inference.enablePrefixCache)
        assertTrue(clamped.offlineOnlyMode)
    }

    @Test
    fun `autoMemoryEnabled defaults to true and respects explicit false`() {
        val defaults = SettingsPreferencesMapper.fromPreferences(emptyPreferences())
        assertTrue(defaults.inference.autoMemoryEnabled)

        val disabled = SettingsPreferencesMapper.fromPreferences(
            mutablePreferencesOf(SettingsPreferencesMapper.KEY_AUTO_MEMORY to false)
        )
        assertFalse(disabled.inference.autoMemoryEnabled)
    }
}

