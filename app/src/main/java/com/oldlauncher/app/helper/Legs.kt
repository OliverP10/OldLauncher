package com.oldlauncher.app.helper

/** Sailings, flights and the like, set out as where each leaves from and when, and where it gets to and when. */
object Legs {
    private val LEG = Regex("""\b(depart\w*)(?: at)? ?\| ?(\d{1,2}[:.]\d\d) ?\| ?([^|\d]{3,40}?) ?\| ?(arriv\w*|expected)(?: at)? ?\| ?(\d{1,2}[:.]\d\d) ?\| ?([^|\d]{3,40}?)(?= ?\||$)""", RegexOption.IGNORE_CASE)

    /** The same said in words, as a time between two places is easily taken with the wrong one. */
    fun plain(line: String): String = LEG.replace(line) { m ->
        val (left, at, from, _, then, to) = m.destructured
        "${if (left.lowercase() == "departed") "LEFT" else "LEAVES"} ${from.trim()} at $at, ARRIVES ${to.trim()} at $then"
    }

    /**
     * What is wrong with an answer about leaving from somewhere, when a time in it is of one that leaves from somewhere
     * else. [lines] are those it says it comes from.
     */
    fun wrongWay(question: String, answer: String, lines: List<String>): String? {
        val legs = lines.flatMap { LEG.findAll(it) }.map { it.destructured }
        if (legs.isEmpty()) return null
        val places = legs.flatMap { (_, _, from, _, _, to) -> listOf(from.trim(), to.trim()) }.distinct()
        val times = HelperRules.timesSaid(answer)
        val leaving = leavesFrom(answer, places) ?: leavesFrom(question, places) ?: return null
        // Both ways may well be told of in the one answer.
        if (places.any { it != leaving && Regex("""\b(from|leav\w+|depart\w*)( \w+)? \Q${it.lowercase()}\E\b""").containsMatchIn(answer.lowercase()) }) return null
        val other = legs.firstOrNull { (_, at, from, _, _, _) ->
            val time = HelperRules.timesSaid(at)
            from.trim() != leaving && time.any { it in times } && legs.none { (_, a, f, _, _, _) -> f.trim() == leaving && HelperRules.timesSaid(a) == time }
        } ?: return null
        val (_, at, from, _, _, to) = other
        return "the $at one leaves ${from.trim()} for ${to.trim()}, and isn't from $leaving"
    }

    private fun leavesFrom(words: String, places: List<String>): String? =
        places.filter { Regex("""\b(from|leav\w+|depart\w*)( \w+)? \Q${it.lowercase()}\E\b""").containsMatchIn(words.lowercase()) }.singleOrNull()
}
