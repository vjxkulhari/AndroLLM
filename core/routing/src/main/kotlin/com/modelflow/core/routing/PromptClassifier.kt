package com.modelflow.core.routing

import com.modelflow.core.model.TaskCategory
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PromptClassifier @Inject constructor() {

    fun classify(prompt: String, hasImageAttachment: Boolean = false, estimatedTokens: Int = 0): TaskCategory {
        if (hasImageAttachment) return TaskCategory.IMAGE_UNDERSTANDING
        if (estimatedTokens > 16000 || prompt.length > 48000) return TaskCategory.LONG_CONTEXT

        val lower = prompt.lowercase()
        return when {
            CODING_KEYWORDS.any { it in lower } || "```" in prompt -> TaskCategory.CODING
            MATH_KEYWORDS.any { it in lower } -> TaskCategory.MATHEMATICS
            REASONING_KEYWORDS.any { it in lower } -> TaskCategory.REASONING
            TRANSLATION_KEYWORDS.any { it in lower } -> TaskCategory.TRANSLATION
            SUMMARIZATION_KEYWORDS.any { it in lower } -> TaskCategory.SUMMARIZATION
            DOCUMENT_KEYWORDS.any { it in lower } -> TaskCategory.DOCUMENT_ANALYSIS
            CREATIVE_KEYWORDS.any { it in lower } -> TaskCategory.CREATIVE_WRITING
            else -> TaskCategory.GENERAL
        }
    }

    companion object {
        private val CODING_KEYWORDS = listOf(
            "kotlin", "python", "java", "javascript", "typescript", "rust", "c++", "sql",
            "function", "class ", "debug", "refactor", "compile", "stacktrace", "regex", "api", "compose"
        )
        private val MATH_KEYWORDS = listOf(
            "solve", "equation", "integral", "derivative", "matrix", "probability", "theorem", "calculate"
        )
        private val REASONING_KEYWORDS = listOf(
            "why", "compare", "analyze", "trade-off", "architecture", "prove", "logic", "evaluate"
        )
        private val TRANSLATION_KEYWORDS = listOf(
            "translate", "translation", "in spanish", "in french", "in german", "in hindi", "in japanese"
        )
        private val SUMMARIZATION_KEYWORDS = listOf(
            "summarize", "summary", "tl;dr", "tldr", "key takeaways", "bullet points"
        )
        private val DOCUMENT_KEYWORDS = listOf(
            "document", "pdf", "report", "contract", "extract from"
        )
        private val CREATIVE_KEYWORDS = listOf(
            "write a story", "poem", "essay", "script", "brainstorm", "creative", "tagline"
        )
    }
}
