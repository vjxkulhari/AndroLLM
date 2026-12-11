package com.modelflow.core.locallm

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

enum class DownloadStatus {
    IDLE, DOWNLOADING, PAUSED, VERIFYING, COMPLETED, FAILED
}

data class ModelDownloadProgress(
    val modelId: String,
    val status: DownloadStatus = DownloadStatus.IDLE,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val error: String? = null
)

@Singleton
class OfflineModelDownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val compatibilityChecker: DeviceCompatibilityChecker
) {
    private val modelsDir: File by lazy {
        File(context.filesDir, "offline_models").apply { mkdirs() }
    }

    private val _downloads = MutableStateFlow<Map<String, ModelDownloadProgress>>(emptyMap())
    val downloads: StateFlow<Map<String, ModelDownloadProgress>> = _downloads.asStateFlow()

    private val activeJobs = mutableMapOf<String, Job>()

    fun getModelFile(model: OfflineCatalogModel): File {
        return model.localFilePath?.let { File(it) } ?: File(modelsDir, model.fileName)
    }

    fun isDownloaded(model: OfflineCatalogModel): Boolean {
        val f = getModelFile(model)
        return f.exists() && f.length() > 1024L
    }

    fun listDownloadedModelIds(): Set<String> {
        return OfflineModelCatalog.builtInModels
            .filter { isDownloaded(it) }
            .map { it.id }
            .toSet()
    }

    fun totalStorageUsedBytes(): Long {
        return modelsDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    fun deleteModel(model: OfflineCatalogModel): Boolean {
        val partFile = File(modelsDir, "${model.fileName}.part")
        if (partFile.exists()) partFile.delete()
        val target = getModelFile(model)
        return if (target.exists()) target.delete() else true
    }

    fun isOnWifi(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    suspend fun downloadModel(
        model: OfflineCatalogModel,
        wifiOnly: Boolean = false
    ): Result<File> = withContext(Dispatchers.IO) {
        if (wifiOnly && !isOnWifi()) {
            val err = "Wi-Fi-only download is enabled. Connect to Wi-Fi to download."
            updateProgress(model.id) { copy(status = DownloadStatus.FAILED, error = err) }
            return@withContext Result.failure(IllegalStateException(err))
        }

        val finalFile = getModelFile(model)
        if (finalFile.exists() && finalFile.length() > 1024L) {
            updateProgress(model.id) {
                copy(status = DownloadStatus.COMPLETED, downloadedBytes = finalFile.length(), totalBytes = finalFile.length())
            }
            return@withContext Result.success(finalFile)
        }

        val snapshot = compatibilityChecker.captureSnapshot()
        if (snapshot.availableStorageBytes < model.requiredFreeStorageBytes) {
            val err = "Insufficient internal storage."
            updateProgress(model.id) { copy(status = DownloadStatus.FAILED, error = err) }
            return@withContext Result.failure(IllegalStateException(err))
        }

        val partFile = File(modelsDir, "${model.fileName}.part")
        val existingBytes = if (partFile.exists()) partFile.length() else 0L

        runCatching {
            val req = Request.Builder()
                .url(model.downloadUrl)
                .apply {
                    if (existingBytes > 0L) header("Range", "bytes=$existingBytes-")
                }
                .get()
                .build()

            okHttpClient.newCall(req).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    throw IllegalStateException("Download failed with HTTP ${response.code}")
                }
                val append = response.code == 206 && existingBytes > 0L
                val body = response.body ?: throw IllegalStateException("Empty response body")
                val totalBytes = if (append) existingBytes + body.contentLength() else body.contentLength().coerceAtLeast(model.downloadSizeBytes)

                var downloaded = if (append) existingBytes else 0L
                var lastTickMs = System.currentTimeMillis()
                var bytesSinceTick = 0L

                FileOutputStream(partFile, append).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    val stream = body.byteStream()
                    while (true) {
                        val read = stream.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        bytesSinceTick += read

                        val now = System.currentTimeMillis()
                        val elapsed = now - lastTickMs
                        if (elapsed >= 400L) {
                            val speed = (bytesSinceTick * 1000L) / elapsed.coerceAtLeast(1L)
                            val remaining = (totalBytes - downloaded).coerceAtLeast(0L)
                            val eta = if (speed > 0L) remaining / speed else null
                            updateProgress(model.id) {
                                copy(
                                    status = DownloadStatus.DOWNLOADING,
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes,
                                    speedBytesPerSec = speed,
                                    etaSeconds = eta,
                                    error = null
                                )
                            }
                            lastTickMs = now
                            bytesSinceTick = 0L
                        }
                    }
                }

                updateProgress(model.id) { copy(status = DownloadStatus.VERIFYING, downloadedBytes = downloaded, totalBytes = totalBytes) }

                model.expectedSha256?.let { expected ->
                    val actual = sha256(partFile)
                    if (!actual.equals(expected, ignoreCase = true)) {
                        partFile.delete()
                        throw IllegalStateException("SHA-256 checksum mismatch.")
                    }
                }

                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                updateProgress(model.id) {
                    copy(status = DownloadStatus.COMPLETED, downloadedBytes = finalFile.length(), totalBytes = finalFile.length(), speedBytesPerSec = 0L, etaSeconds = 0L)
                }
                finalFile
            }
        }.onFailure { err ->
            if (err is CancellationException) {
                updateProgress(model.id) { copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0L) }
            } else {
                updateProgress(model.id) { copy(status = DownloadStatus.FAILED, error = err.message ?: "Download failed", speedBytesPerSec = 0L) }
            }
        }
    }

    private fun updateProgress(modelId: String, transform: ModelDownloadProgress.() -> ModelDownloadProgress) {
        _downloads.update { map ->
            val current = map[modelId] ?: ModelDownloadProgress(modelId = modelId)
            map + (modelId to current.transform())
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
