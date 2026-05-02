package com.cantamony.aicoreintelligenceapi.service.integration

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * LLM 없이 한국어 상대 일자(그제·어제·오늘·내일·모레)를 [Asia/Seoul] 등 타임존 기준 [LocalDate]로 고정한다.
 * 메시지에 가장 **앞쪽**에 나타나는 키워드 하나만 사용한다.
 */
object DatedSearchRelativeDateResolver {

    private val relativeKeywords: List<Pair<String, Long>> = listOf(
        "그제" to -2L,
        "어제" to -1L,
        "오늘" to 0L,
        "내일" to 1L,
        "모레" to 2L
    )

    private val keywordSet: Set<String> = relativeKeywords.map { it.first }.toSet()

    /**
     * 상대 일자 키워드가 없으면 null.
     */
    fun resolve(message: String, zoneId: ZoneId): LocalDate? {
        val today = ZonedDateTime.now(zoneId).toLocalDate()
        var bestIndex: Int? = null
        var bestOffset: Long? = null
        for ((word, offset) in relativeKeywords) {
            var from = 0
            while (from <= message.length) {
                val idx = message.indexOf(word, from)
                if (idx < 0) break
                if (isWholeWord(message, idx, word.length)) {
                    if (bestIndex == null || idx < bestIndex) {
                        bestIndex = idx
                        bestOffset = offset
                    }
                }
                from = idx + 1
            }
        }
        val off = bestOffset ?: return null
        return today.plusDays(off)
    }

    /**
     * 상대 일자 단어(공백 구분 토큰)를 제거해 검색 주제만 남긴다.
     */
    fun stripRelativeKeywords(message: String): String =
        message.split(Regex("\\s+"))
            .filter { it.isNotEmpty() && it !in keywordSet }
            .joinToString(" ")

    private fun isWholeWord(text: String, index: Int, len: Int): Boolean {
        val beforeOk = index == 0 || text[index - 1].isWhitespace()
        val afterIdx = index + len
        val afterOk = afterIdx >= text.length || text[afterIdx].isWhitespace()
        return beforeOk && afterOk
    }
}
