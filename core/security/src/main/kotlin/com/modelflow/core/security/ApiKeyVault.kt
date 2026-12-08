package com.modelflow.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "modelflow_key_vault")

@Singleton
class ApiKeyVault @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cryptoManager: KeystoreCryptoManager
) {
    suspend fun storeKey(keyId: String, rawApiKey: String) {
        val encrypted = cryptoManager.encrypt(rawApiKey.trim())
        val prefKey = stringPreferencesKey("enc_key_$keyId")
        context.vaultDataStore.edit { prefs ->
            prefs[prefKey] = encrypted
        }
    }

    suspend fun getKey(keyId: String): String? {
        val prefKey = stringPreferencesKey("enc_key_$keyId")
        val prefs = context.vaultDataStore.data.first()
        val encrypted = prefs[prefKey] ?: return null
        return runCatching { cryptoManager.decrypt(encrypted) }.getOrNull()
    }

    suspend fun deleteKey(keyId: String) {
        val prefKey = stringPreferencesKey("enc_key_$keyId")
        context.vaultDataStore.edit { prefs ->
            prefs.remove(prefKey)
        }
    }

    suspend fun clearAllKeys() {
        context.vaultDataStore.edit { it.clear() }
    }
}
