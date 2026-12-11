package com.modelflow.core.locallm

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

enum class CompatibilityStatus(val label: String) {
    RECOMMENDED("Recommended"),
    COMPATIBLE("Compatible"),
    LIMITED_PERFORMANCE("Limited Performance"),
    NOT_RECOMMENDED("Not Recommended"),
    INSUFFICIENT_STORAGE("Insufficient Storage"),
    UNSUPPORTED("Unsupported")
}

data class DeviceHardwareSnapshot(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val availableStorageBytes: Long,
    val primaryAbi: String,
    val androidSdk: Int,
    val thermalStatus: Int
) {
    val totalRamGb: Double get() = totalRamBytes / (1024.0 * 1024.0 * 1024.0)
    val availableRamGb: Double get() = availableRamBytes / (1024.0 * 1024.0 * 1024.0)
    val availableStorageGb: Double get() = availableStorageBytes / (1024.0 * 1024.0 * 1024.0)
}

data class ModelCompatibilityAssessment(
    val status: CompatibilityStatus,
    val estimatedMinRamBytes: Long,
    val recommendedContextLength: Int,
    val warningMessage: String? = null
)

@Singleton
class DeviceCompatibilityChecker @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun captureSnapshot(): DeviceHardwareSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val statFs = StatFs(context.filesDir.absolutePath)
        val availStorage = statFs.availableBytes

        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.currentThermalStatus ?: 0
        } else 0

        return DeviceHardwareSnapshot(
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            availableStorageBytes = availStorage,
            primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            androidSdk = Build.VERSION.SDK_INT,
            thermalStatus = thermal
        )
    }

    /**
     * Estimates working RAM = model weights + KV cache + compute buffers + OS headroom.
     */
    fun estimateWorkingRamBytes(model: OfflineCatalogModel, contextLength: Int = model.contextLength): Long {
        val weightsBytes = model.downloadSizeBytes
        val kvCacheBytes = (model.parameterBillions * contextLength * 32_000.0).toLong()
        val computeBufferBytes = 128L * 1024L * 1024L
        val osOverheadBytes = 256L * 1024L * 1024L
        return weightsBytes + kvCacheBytes + computeBufferBytes + osOverheadBytes
    }

    fun assess(
        model: OfflineCatalogModel,
        snapshot: DeviceHardwareSnapshot,
        isAlreadyDownloaded: Boolean
    ): ModelCompatibilityAssessment {
        val supportedAbis = setOf("arm64-v8a", "x86_64", "armeabi-v7a")
        if (snapshot.primaryAbi !in supportedAbis) {
            return ModelCompatibilityAssessment(
                status = CompatibilityStatus.UNSUPPORTED,
                estimatedMinRamBytes = estimateWorkingRamBytes(model),
                recommendedContextLength = 1024,
                warningMessage = "Unsupported CPU architecture (${snapshot.primaryAbi})."
            )
        }

        if (!isAlreadyDownloaded && snapshot.availableStorageBytes < model.requiredFreeStorageBytes) {
            return ModelCompatibilityAssessment(
                status = CompatibilityStatus.INSUFFICIENT_STORAGE,
                estimatedMinRamBytes = estimateWorkingRamBytes(model),
                recommendedContextLength = 1024,
                warningMessage = "Not enough free storage to download this model."
            )
        }

        val conservativeCtx = if (snapshot.totalRamGb <= 3.2) minOf(model.contextLength, 1024) else model.contextLength
        val minRamBytes = estimateWorkingRamBytes(model, conservativeCtx)

        return when {
            snapshot.availableRamBytes < (minRamBytes * 0.85).toLong() -> ModelCompatibilityAssessment(
                status = CompatibilityStatus.NOT_RECOMMENDED,
                estimatedMinRamBytes = minRamBytes,
                recommendedContextLength = 1024,
                warningMessage = "Available RAM is below estimated working memory."
            )
            snapshot.totalRamGb >= model.recommendedTotalRamGb && snapshot.availableRamBytes >= minRamBytes -> ModelCompatibilityAssessment(
                status = CompatibilityStatus.RECOMMENDED,
                estimatedMinRamBytes = minRamBytes,
                recommendedContextLength = conservativeCtx
            )
            snapshot.availableRamBytes >= minRamBytes -> ModelCompatibilityAssessment(
                status = CompatibilityStatus.COMPATIBLE,
                estimatedMinRamBytes = minRamBytes,
                recommendedContextLength = conservativeCtx
            )
            else -> ModelCompatibilityAssessment(
                status = CompatibilityStatus.LIMITED_PERFORMANCE,
                estimatedMinRamBytes = minRamBytes,
                recommendedContextLength = 1024,
                warningMessage = "May run slowly or require reduced context length."
            )
        }
    }
}
