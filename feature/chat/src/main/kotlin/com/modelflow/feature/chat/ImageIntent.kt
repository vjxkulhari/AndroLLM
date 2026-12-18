package com.modelflow.feature.chat

/** Only classify explicit creation requests. Quoted examples and questions stay in text chat. */
internal object ImageIntent {
    private fun words(pattern: String) =
        Regex("""(?<![\p{L}\p{M}\p{N}_])(?:$pattern)(?![\p{L}\p{M}\p{N}_])""")

    private val subject = words(
        "images?|pictures?|photos?|pic|illustration|artwork|poster|wallpaper|logo|thumbnail|portrait|banner|sketch|drawing|painting|avatar|sticker|infographic|" +
            "tasveer|tasvir|chitra|चित्र|तस्वीर|तसवीर|इमेज|फ़ोटो|फोटो|पोस्टर|लोगो|थंबनेल|वॉलपेपर|पेंटिंग|स्केच|बैनर"
    )
    private val creation = words(
        "generate|create|make|design|render|draw|paint|illustrate|sketch|bana(?:o|do|iye|iyein|a|ao)?|bna(?:o|do)?|" +
            "बना|बनाओ|बनादो|बनाएं|बनाएँ|बनाइए|बनाइये|बनाकर|खींचो|जनरेट|क्रिएट|डिजाइन|डिज़ाइन"
    )
    private val directArt = Regex("""^(?:please\s+)?(?:draw|paint|illustrate|sketch)\s+(?!up\b|attention\b|a conclusion\b|conclusions?\b|a comparison\b|parallels?\b|the line\b|a blank\b|lots\b|cards?\b|out\b|how\b|why\b|the concept\b).+""")
    private val meta = words(
        "prompts?|प्रॉम्प्ट|प्राम्प्ट|प्रॉम्पट|प्रॉम्पट्स|prompting|describe|description|analy[sz]e|explain|explanation|summari[sz]e|identify|understand|read|recognize|extract|ocr|caption|translate|review|evaluate|critique|inspect|detect|compare|edit|resize|convert|upload|attached|screenshot|" +
            "why|how|what|which|tutorial|steps|instructions|code|script|example|ideas?|suggest|write|writing|don't|don’t|do not|never|not|can't|cannot|" +
            "classifier|recognition|generator|viewer|dataset|converter|resizer|editor|gallery|compression|search|api|docker|disk image|system image|image analysis|image processing|" +
            "kaise|kya hai|batao|samjhao|likho|likh|mat|nahi|कैसे|क्या है|बताओ|बताएं|समझाओ|लिखो|लिख|वर्णन|विश्लेषण|पढ़ो|मत|नहीं"
    )
    private val command = Regex("""^/image(?:\s+|$)""", RegexOption.IGNORE_CASE)
    private val spaces = Regex("""\s+""")
    private val quoted = Regex("""["“‘]\s*(?:generate|create|make|design|draw|एक|एकदम)\s+""")
    private val request = Regex("""^(?:(?:please|plz|pls|kindly|can you|could you|would you|will you|i want you to|i need you to|help me|hey|hi)[, ]+)*(?:generate|create|make|design|render|draw|paint|illustrate|sketch)\b""")
    private val nounFirst = Regex("""^(?:image|poster|photo|picture|logo|wallpaper|thumbnail)\s+(?:generate|create|banao|bnao)\b""")
    private val hindiRequest = words("bana(?:o|do|iye|iyein|a|ao)?|bna(?:o|do)?|karo|kar do|kijiye|kardo|बना|बनाओ|बनादो|बनाएं|बनाएँ|बनाइए|बनाइये|बनाकर|करो|कर दो|कीजिए|करें|खींचो")

    fun prompt(text: String, hasAttachment: Boolean): String? {
        val raw = text.trim()
        if (hasAttachment) return null
        if (command.containsMatchIn(raw)) return raw.replaceFirst(command, "").trim()
        val s = raw.lowercase().replace(spaces, " ")
        if (s.startsWith("/") || meta.containsMatchIn(s) || quoted.containsMatchIn(s)) return null
        if (directArt.containsMatchIn(s)) return raw
        if (ImageModelRequest.hasCreationCue(s) && creation.containsMatchIn(s) &&
            (subject.containsMatchIn(s) || hindiRequest.containsMatchIn(s) || words("draw|paint").containsMatchIn(s)))
            return raw
        if (!subject.containsMatchIn(s) || !creation.containsMatchIn(s)) return null
        return raw.takeIf { request.containsMatchIn(s) || hindiRequest.containsMatchIn(s) || nounFirst.containsMatchIn(s) }
    }
}
