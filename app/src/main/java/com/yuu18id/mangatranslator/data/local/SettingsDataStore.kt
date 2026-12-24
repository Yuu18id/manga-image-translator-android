package com.yuu18id.mangatranslator.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.yuu18id.mangatranslator.data.security.SecurityCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsDataStore @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {
    val preferencesFlow: Flow<Preferences> = dataStore.data

    suspend fun editPreferences(transform: (MutablePreferences) -> Unit) {
        dataStore.edit(transform)
    }

    suspend fun saveConfigString(keyName: String, value: String) {
        val key = stringPreferencesKey(keyName)
        dataStore.edit { preferences ->
            preferences[key] = value
        }
    }

    fun getConfigString(keyName: String, defaultValue: String): Flow<String> {
        val key = stringPreferencesKey(keyName)
        return dataStore.data.map { preferences ->
            preferences[key] ?: defaultValue
        }
    }

    suspend fun saveConfigInt(keyName: String, value: Int) {
        val key = intPreferencesKey(keyName)
        dataStore.edit { preferences ->
            preferences[key] = value
        }
    }

    fun getConfigInt(keyName: String, defaultValue: Int): Flow<Int> {
        val key = intPreferencesKey(keyName)
        return dataStore.data.map { preferences ->
            preferences[key] ?: defaultValue
        }
    }

    suspend fun saveConfigBoolean(keyName: String, value: Boolean) {
        val key = booleanPreferencesKey(keyName)
        dataStore.edit { preferences ->
            preferences[key] = value
        }
    }

    fun getConfigBoolean(keyName: String, defaultValue: Boolean): Flow<Boolean> {
        val key = booleanPreferencesKey(keyName)
        return dataStore.data.map { preferences ->
            preferences[key] ?: defaultValue
        }
    }

    suspend fun saveApiKey(service: String, apiKey: String): Boolean {
        val key = stringPreferencesKey("api_key_$service")
        val encryptionResult = SecurityCrypto.encryptDetailed(apiKey)
        if (!encryptionResult.isEncrypted && apiKey.isNotBlank()) {
            android.util.Log.w(
                "SettingsDataStore",
                "KeyStore encryption failed for $service: ${encryptionResult.error?.message}. Storing fallback plaintext."
            )
        }
        dataStore.edit { preferences ->
            preferences[key] = encryptionResult.result
        }
        return encryptionResult.isEncrypted
    }

    fun getApiKey(service: String): Flow<String> {
        val key = stringPreferencesKey("api_key_$service")
        return dataStore.data
            .map { preferences -> preferences[key] ?: "" }
            .distinctUntilChanged()
            .map { stored -> SecurityCrypto.decrypt(stored) }
    }

    fun hasUnencryptedApiKeys(services: Iterable<String>): Flow<Boolean> {
        return dataStore.data.map { preferences ->
            containsUnencryptedApiKey(services.map { service -> preferences[stringPreferencesKey("api_key_$service")] })
        }.distinctUntilChanged()
    }

    companion object {
        internal fun containsUnencryptedApiKey(storedValues: Iterable<String?>): Boolean {
            return storedValues.any { stored ->
                !stored.isNullOrBlank() &&
                    !SecurityCrypto.isEncrypted(stored)
            }
        }
    }
}
