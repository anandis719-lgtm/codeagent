package com.v.agent.data.termux

object CommandSafety {
    sealed class Verdict {
        data class Allowed(val normalized: String) : Verdict()
        data class Blocked(val reason: String) : Verdict()
    }

    private data class Rule(val regex: Regex, val reason: String)
    private val rules = listOf(
        Rule(Regex("""(^|[;&|]\s*)rm\s+(-[a-zA-Z]*\s+)*-?[a-zA-Z]*r[a-zA-Z]*f?\s+(/|~|${'$'}HOME)\s*($|[;&|\s])""", RegexOption.IGNORE_CASE), "recursive delete of root/home"),
        Rule(Regex("""\brm\s+-[a-zA-Z]*r[a-zA-Z]*f?\s+(/|~|${'$'}HOME)(\s|$)""", RegexOption.IGNORE_CASE), "recursive force delete on root/home"),
        Rule(Regex("""\bmkfs(\.[a-z0-9]+)?\b""", RegexOption.IGNORE_CASE), "filesystem format"),
        Rule(Regex("""\bdd\s+if=.*\sof=""", RegexOption.IGNORE_CASE), "raw disk write with dd"),
        Rule(Regex("""\bcurl\b[^\n|]*\|\s*(sh|bash|zsh|dash)\b""", RegexOption.IGNORE_CASE), "curl piped to shell"),
        Rule(Regex("""\bwget\b[^\n|]*\|\s*(sh|bash|zsh|dash)\b""", RegexOption.IGNORE_CASE), "wget piped to shell"),
        Rule(Regex("""(^|[;&|]\s*)(shutdown|reboot|halt)\b""", RegexOption.IGNORE_CASE), "system power control"),
        Rule(Regex("""\b(chmod|chown)\s+-R\s+/\s""", RegexOption.IGNORE_CASE), "recursive permission change on /"),
        Rule(Regex(""":\(\)\s*\{\s*:\|:\&\s*\}\s*;?\s*:""", RegexOption.IGNORE_CASE), "fork bomb"),
    )

    fun check(command: String): Verdict {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return Verdict.Blocked("empty command")
        for (rule in rules) {
            if (rule.regex.containsMatchIn(trimmed)) return Verdict.Blocked(rule.reason)
        }
        // Split chained commands and check each segment too
        trimmed.split(Regex("""[;&|\n]""")).map { it.trim() }.filter { it.isNotBlank() }.forEach { seg ->
            for (rule in rules) {
                if (rule.regex.containsMatchIn(seg)) return Verdict.Blocked("${rule.reason} (in chained segment)")
            }
        }
        return Verdict.Allowed(trimmed)
    }
}
