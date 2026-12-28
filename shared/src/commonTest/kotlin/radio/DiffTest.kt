package radio

import kotlin.test.Test
import kotlin.test.assertEquals

class DiffTest {
    private fun changed(old: String, new: String) = diffWords(old, new).filter { it.changed }.map { it.text }

    @Test
    fun marksReplacedWord() {
        assertEquals(
            listOf(DiffPart("오늘", false), DiffPart("납품은", true), DiffPart("세 시입니다", false)),
            diffWords("오늘 남풍은 세 시입니다", "오늘 납품은 세 시입니다"),
        )
    }

    @Test
    fun marksSpacingCorrection() = assertEquals(listOf("할 수"), changed("지금 할수 있습니다", "지금 할 수 있습니다"))

    @Test
    fun ignoresPunctuationAndCase() = assertEquals(emptyList(), changed("ok 지금 출발합니다", "OK, 지금 출발합니다."))

    @Test
    fun standalonePunctuationIsNotAChange() = assertEquals(emptyList(), changed("네 갑니다", "네 - 갑니다"))

    @Test
    fun handlesEmptyText() {
        assertEquals(emptyList(), diffWords("안녕", ""))
        assertEquals(listOf(DiffPart("안녕 하세요", true)), diffWords("", "안녕 하세요"))
    }
}
