package io.github.warleysr.dechainer.utils

object BlockedWordMatcher {

    private const val SEPARATOR_CLASS = """[\s\._\-*~,/'"\\|`´^]"""

    private val CHAR_MAP = mapOf(
        'a' to "[aA4@áàâãäÁÀÂÃÄ]",
        'b' to "[bB8ß]",
        'c' to "[cCçÇkK<¢]",
        'd' to "[dD]",
        'e' to "[eE3éèêëÉÈÊË&€]",
        'f' to "[fF]",
        'g' to "[gG69]",
        'h' to "[hH#]",
        'i' to "[iI1!|íìîïÍÌÎÏl]",
        'j' to "[jJ]",
        'k' to "[kK]",
        'l' to "[lL1|!iI£]",
        'm' to "[mM]",
        'n' to "[nNñÑ]",
        'o' to "[oO0óòôõöÓÒÔÕÖØ]",
        'p' to "[pP]",
        'q' to "[qQ9]",
        'r' to "[rR]",
        's' to "[sS5$§zZ]",
        't' to "[tT7+†]",
        'u' to "[uUúùûüÚÙÛÜvVµ]",
        'v' to "[vVuU]",
        'w' to "[wW]",
        'x' to "[xX×]",
        'y' to "[yYýÝ¥]",
        'z' to "[zZ2sS]"
    )

    private val CHAR_SETS: Map<Char, Set<Char>> = CHAR_MAP.mapValues { (_, pattern) ->
        pattern.removePrefix("[").removeSuffix("]").toSet()
    }

    /**
     * Builds a Regex pattern that matches [rawWord] while resisting common obfuscation/bypass techniques:
     * - Spacing / punctuation between characters (e.g. "b uceta", "b.u.c.e.t.a", "b_uceta")
     * - Leetspeak substitutions and homoglyphs (e.g. "cuz1nho", "buc3t4", "p0rn0")
     * - Repeated characters (e.g. "buuuuceta")
     * - Preserves word boundaries using Unicode character classes so that short words (e.g. "cu")
     *   do not cause false positives in safe compound words (e.g. "escudo", "documento").
     *
     * Uses collapsed runs and possessive quantifiers to avoid catastrophic backtracking (ReDoS).
     */
    fun buildRegex(rawWord: String): Regex {
        val trimmed = rawWord.trim()
        if (trimmed.isEmpty()) {
            return Regex("(?!)") // Matches nothing
        }

        val phraseWords = trimmed.split(Regex("\\s+"))
        val wordPatterns = phraseWords.map { word -> buildWordPattern(word) }

        val interWordSep = "$SEPARATOR_CLASS++"
        val body = wordPatterns.joinToString(separator = interWordSep)

        val patternString = "(?<![\\p{L}\\p{N}])$body(?![\\p{L}\\p{N}])"
        return Regex(patternString, RegexOption.IGNORE_CASE)
    }

    private data class CharToken(
        val atom: String,
        val chars: Set<Char>,
        val repeated: Boolean
    )

    private fun buildWordPattern(word: String): String {
        val tokens = mutableListOf<CharToken>()
        for (ch in word) {
            val lower = ch.lowercaseChar()
            val atom = CHAR_MAP[lower] ?: Regex.escape(ch.toString())
            val chars = CHAR_SETS[lower] ?: setOf(ch, lower, ch.uppercaseChar())
            val last = tokens.lastOrNull()
            if (last != null && last.atom == atom) {
                tokens[tokens.lastIndex] = last.copy(repeated = true)
            } else {
                tokens.add(CharToken(atom = atom, chars = chars, repeated = false))
            }
        }

        val sb = StringBuilder()
        var overlappingChain = 0
        for (i in tokens.indices) {
            val current = tokens[i]
            val next = tokens.getOrNull(i + 1)
            val overlapsNext = next != null && current.chars.any { it in next.chars }
            val usePossessive = if (overlapsNext) {
                overlappingChain++
                overlappingChain > 2
            } else {
                overlappingChain = 0
                true
            }

            if (current.repeated) {
                if (usePossessive) {
                    sb.append("(?:")
                        .append(current.atom).append("{2,}+|")
                        .append(current.atom).append("++(?:")
                        .append(SEPARATOR_CLASS).append("++")
                        .append(current.atom).append("++)++)")
                } else {
                    sb.append("(?:")
                        .append(current.atom).append("{2,}|")
                        .append(current.atom).append("+(?:")
                        .append(SEPARATOR_CLASS).append("++")
                        .append(current.atom).append("+)+)")
                }
            } else {
                sb.append(current.atom).append(if (usePossessive) "++" else "+")
            }

            if (next != null) {
                val sepOverlapsNext = '|' in next.chars
                sb.append(SEPARATOR_CLASS).append(if (sepOverlapsNext) "*" else "*+")
            }
        }
        return sb.toString()
    }
}
