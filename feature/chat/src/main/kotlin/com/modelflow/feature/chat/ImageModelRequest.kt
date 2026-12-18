package com.modelflow.feature.chat

internal class ImageRouteError(val hint: String) : Exception(hint)

internal object ImageModelRequest {
    private val aliases = mapOf(
        "nano banana" to "gemini-2.5-flash-image",
        "nano banana pro" to "gemini-3-pro-image",
        "nano banana 2" to "gemini-3.1-flash-image",
        "nano banana 2 lite" to "gemini-3.1-flash-lite-image",
        "नैनो बनाना" to "gemini-2.5-flash-image"
    )
    private const val id = """[a-z0-9][a-z0-9._:/-]*"""
    private const val known = """nano[ -]?banana(?:[ -](?:pro|[0-9]+(?: lite)?))?|नैनो बनाना|gpt[ -]image[ -][0-9.]+(?:[ -]mini)?"""
    private val choice = Regex(
        """(?i)(?:^|[\s,])(?:--model(?:=|\s+)|model\s*[:=]\s*|(?:use|using|via|with)\s+(?:the\s+)?model\s+)($known|$id)"""
    )
    private const val specific = """(?:gpt|gemini|flux|dall-e|imagen|stable-diffusion)[-.:][a-z0-9._:-]+|$id/$id|midjourney|flux|imagen|dall-e|stable diffusion"""
    private val named = Regex(
        """(?i)(?:^|[\s,])(?:using|use|via)\s+($known|$specific|$id[-/:]$id)(?=[\s,!.?]|$)"""
    )
    private val withModel = Regex("""(?i)(?:^|\s)with\s+($known|$specific)(?:\s+model)?[.!]?$""")
    private val hindi = Regex(
        """(?i)(?:^|[\s,])($known|$specific|$id[-/:]$id)(?:\s+model)?\s+(?:se|से|ka use|का इस्तेमाल)(?:\s|$)"""
    )
    private val leading = Regex("""(?i)^(?:please\s+)?(?:use|using)\s+(.{1,65}?),?\s+(?:to\s+)?(?:draw|make|create|generate|design|paint)\s""")
    private val flag = Regex("""(?i)^--model(?:=|\s+)(?:$known|$id)(?:\s+|$)""")

    fun description(raw: String) = raw.replaceFirst(flag, "").trim()
    fun hasCreationCue(raw: String) = hindi.containsMatchIn(raw) || leading.containsMatchIn(raw)

    private fun normalize(name: String): String {
        val text = name.trimEnd('.', ',', '!').lowercase()
        val banana = text.replace('-', ' ').replace("nanobanana", "nano banana")
        return aliases[banana] ?: if (text.startsWith("gpt image ")) text.replace(' ', '-') else text
    }

    // Only explicit instrument/model cues are binding. An object in the picture is not a selector.
    fun resolve(raw: String, ids: Collection<String>): String? {
        val names = listOf(choice, named, withModel, hindi, leading).flatMap { pattern ->
            pattern.findAll(raw).map { it.groupValues[1].removePrefix("model ") }
        }.toMutableList()
        // Also accept exact catalog IDs with no separator in an explicit model position.
        for (model in ids) {
            val token = Regex.escape(model)
            if (Regex("""(?i)(?:^|\s)(?:(?:using|via|use)\s+$token(?=\s|$)|$token\s+(?:se|से)(?=\s|$))""")
                    .containsMatchIn(raw)) names += model
        }
        val wanted = names.map(::normalize).distinct()
        if (wanted.isEmpty() && !raw.startsWith("--model")) return null
        if (wanted.size != 1 || description(raw).isBlank() ||
            Regex("""(?i)\b(?:or|and|ya)\s+($known|$id[-/:]$id)""").containsMatchIn(raw))
            throw ImageRouteError("Specify one exact image model ID and a description with /image --model <id> …")
        val target = wanted.single()
        val exact = ids.distinct().filter { it.equals(target, true) }
        val alias = names.any { it.lowercase().replace('-', ' ').replace("nanobanana", "nano banana") in aliases }
        val matches = if (!alias) exact else exact.ifEmpty {
            ids.distinct().filter {
                val qualified = "google/$target"
                it.equals(qualified, true) || (target in aliases.values &&
                    (it.equals("$target-preview", true) || it.equals("$qualified-preview", true)))
            }
        }
        if (matches.isEmpty()) throw ImageRouteError(
            "Requested image model unavailable. Check its exact ID, provider and active key, or remove the model name.")
        if (matches.size != 1) throw ImageRouteError(
            "Multiple image models match. Use /image --model <exact-id> followed by your description.")
        return matches.single()
    }
}
