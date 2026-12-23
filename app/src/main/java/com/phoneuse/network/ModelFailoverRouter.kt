package com.phoneuse.network

import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class ModelRouteTarget(
    val baseUrl: String,
    val modelId: String,
    val apiKey: String = "",
    val label: String = "",
) {
    val key: String get() = "${baseUrl.trim().trimEnd('/')}|${modelId.trim()}"
    val isConfigured: Boolean get() = baseUrl.isNotBlank() && modelId.isNotBlank()
}

/**
 * Manages ordered fallback model chains (Primary + Backup 1 + Backup 2) for both Master AI
 * and Main Solver. Any HTTP 429, 5xx, image error, or timeout places (baseUrl + modelId)
 * on a 60-second cooldown and immediately routes to the next healthy target.
 */
object ModelFailoverRouter {
    const val COOLDOWN_MS = 60_000L

    private val cooldownUntilMs = ConcurrentHashMap<String, Long>()

    fun isCoolingDown(target: ModelRouteTarget, nowMs: Long = System.currentTimeMillis()): Boolean {
        val until = cooldownUntilMs[target.key] ?: return false
        if (nowMs >= until) {
            cooldownUntilMs.remove(target.key)
            return false
        }
        return true
    }

    fun remainingCooldownSeconds(target: ModelRouteTarget, nowMs: Long = System.currentTimeMillis()): Long {
        val until = cooldownUntilMs[target.key] ?: return 0L
        return ((until - nowMs) / 1000L).coerceAtLeast(0L)
    }

    fun markFailure(target: ModelRouteTarget, statusCode: Int? = null, errorMessage: String? = null) {
        if (shouldTripCooldown(statusCode, errorMessage)) {
            cooldownUntilMs[target.key] = System.currentTimeMillis() + COOLDOWN_MS
        }
    }

    fun clearCooldowns() {
        cooldownUntilMs.clear()
    }

    fun shouldTripCooldown(statusCode: Int?, errorMessage: String?): Boolean {
        if (statusCode == 429 || (statusCode != null && statusCode in 500..599)) return true
        val msg = errorMessage?.lowercase().orEmpty()
        return msg.contains("timeout") ||
            msg.contains("timed out") ||
            msg.contains("does not support image") ||
            msg.contains("image_url") ||
            msg.contains("inlinedata") ||
            msg.contains("rate limit") ||
            msg.contains("overloaded")
    }

    /** Returns healthy configured targets in order; if all are cooling down, falls back to full list. */
    fun orderedCandidates(chain: List<ModelRouteTarget>): List<ModelRouteTarget> {
        val configured = chain.filter { it.isConfigured }
        val healthy = configured.filterNot { isCoolingDown(it) }
        return healthy.ifEmpty { configured }
    }

    /** Executes [block] across the ordered fallback chain, tripping 60s cooldowns on failures. */
    suspend fun <T> executeWithFailover(
        chain: List<ModelRouteTarget>,
        onFailover: (failed: ModelRouteTarget, reason: String, next: ModelRouteTarget?) -> Unit = { _, _, _ -> },
        block: suspend (ModelRouteTarget) -> T,
    ): T {
        val candidates = orderedCandidates(chain)
        require(candidates.isNotEmpty()) { "No model configured in fallback chain" }
        var lastError: Throwable? = null
        for (idx in candidates.indices) {
            val target = candidates[idx]
            try {
                return block(target)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                lastError = t
                val status = (t as? UniversalAiException)?.statusCode
                markFailure(target, status, t.message)
                val next = candidates.getOrNull(idx + 1)
                onFailover(target, t.message ?: "error", next)
            }
        }
        throw lastError ?: IllegalStateException("All fallback models failed")
    }
}
