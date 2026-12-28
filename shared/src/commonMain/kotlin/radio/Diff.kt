package radio

/** A run of v2 text. [changed] marks words that v1 did not have. */
data class DiffPart(val text: String, val changed: Boolean)

/**
 * Marks the words of [new] that differ from [old], using a word-level longest common subsequence.
 * Punctuation and letter case are ignored: browser speech recognition returns text without
 * punctuation, so comparing it would mark the end of every sentence.
 */
fun diffWords(old: String, new: String): List<DiffPart> {
    val oldWords = old.words().map { it.comparable() }
    val newWords = new.words()
    val newKeys = newWords.map { it.comparable() }

    val lcs = Array(oldWords.size + 1) { IntArray(newKeys.size + 1) }
    for (i in oldWords.indices.reversed()) {
        for (j in newKeys.indices.reversed()) {
            lcs[i][j] = if (oldWords[i] == newKeys[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
        }
    }

    val changed = BooleanArray(newKeys.size) { newKeys[it].isNotEmpty() }
    var i = 0
    var j = 0
    while (i < oldWords.size && j < newKeys.size) {
        when {
            oldWords[i] == newKeys[j] -> { changed[j] = false; i++; j++ }
            lcs[i + 1][j] >= lcs[i][j + 1] -> i++
            else -> j++
        }
    }

    val parts = mutableListOf<DiffPart>()
    newWords.forEachIndexed { index, word ->
        val last = parts.lastOrNull()
        if (last?.changed == changed[index]) {
            parts[parts.lastIndex] = last.copy(text = "${last.text} $word")
        } else {
            parts += DiffPart(word, changed[index])
        }
    }
    return parts
}

private fun String.words() = split(Regex("\\s+")).filter { it.isNotEmpty() }

private fun String.comparable() = filter { it.isLetterOrDigit() }.lowercase()
