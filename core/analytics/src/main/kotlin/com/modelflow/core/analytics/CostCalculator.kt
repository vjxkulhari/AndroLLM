package com.modelflow.core.analytics

import com.modelflow.core.model.ModelInfo
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CostCalculator @Inject constructor() {

    fun estimateCostUsd(
        model: ModelInfo,
        inputTokens: Int?,
        outputTokens: Int?
    ): Double? {
        val inPrice = model.inputPricePerMillionUsd ?: return null
        val outPrice = model.outputPricePerMillionUsd ?: return null
        val inTok = inputTokens ?: 0
        val outTok = outputTokens ?: 0
        return (inTok / 1_000_000.0) * inPrice + (outTok / 1_000_000.0) * outPrice
    }

    fun formatCost(costUsd: Double?, showInr: Boolean, usdToInrRate: Double): String {
        if (costUsd == null) return "Unknown"
        return if (showInr) {
            val inr = costUsd * usdToInrRate
            "₹%.4f".format(inr)
        } else {
            "$%.5f".format(costUsd)
        }
    }
}
