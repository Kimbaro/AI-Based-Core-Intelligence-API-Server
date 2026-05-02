package com.cantamony.aicoreintelligenceapi.service.integration

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * 날짜 게이트 LLM이 `normalizedDate`에 ISO가 아닌 형태로 줄 때도 [LocalDate]로 해석해 `YYYY-MM-DD`로 맞춘다.
 * (연·월·일 숫자, 슬래시/마침표, 한글 «년 월 일» 등)
 */
object DatedSearchDateNormalizer {

    private val isoStrict = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private val formatters: List<DateTimeFormatter> = listOf(
        DateTimeFormatter.ISO_LOCAL_DATE,
        DateTimeFormatter.ofPattern("yyyy-M-d"),
        DateTimeFormatter.ofPattern("yyyy-MM-d"),
        DateTimeFormatter.ofPattern("yyyy-M-dd"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd"),
        DateTimeFormatter.ofPattern("yyyy/M/d"),
        DateTimeFormatter.ofPattern("yyyy/MM/d"),
        DateTimeFormatter.ofPattern("yyyy/M/dd"),
        DateTimeFormatter.ofPattern("yyyy.MM.dd"),
        DateTimeFormatter.ofPattern("yyyy.M.d"),
        DateTimeFormatter.ofPattern("yyyy.MM.d"),
        DateTimeFormatter.ofPattern("yyyy.M.dd"),
        DateTimeFormatter.ofPattern("yyyy년 M월 d일", Locale.KOREA),
        DateTimeFormatter.ofPattern("yyyy년M월d일", Locale.KOREA),
        DateTimeFormatter.ofPattern("yyyy년MM월dd일", Locale.KOREA),
        DateTimeFormatter.ofPattern("yyyy년 MM월 dd일", Locale.KOREA),
        DateTimeFormatter.ofPattern("yyyy년 M월 dd일", Locale.KOREA),
        DateTimeFormatter.ofPattern("yyyy년 MM월 d일", Locale.KOREA)
    )

    fun toIsoDateOrNull(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val collapsed = normalizeFullWidthDigits(raw.trim()).replace(Regex("\\s+"), " ")
        if (isoStrict.matches(collapsed)) {
            return runCatching { LocalDate.parse(collapsed) }.getOrNull()?.toString()
        }
        for (f in formatters) {
            try {
                return LocalDate.parse(collapsed, f).toString()
            } catch (_: DateTimeParseException) {
                // try next
            }
        }
        return null
    }

    private fun normalizeFullWidthDigits(s: String): String = buildString(s.length) {
        for (ch in s) {
            append(
                if (ch in '０'..'９') {
                    val d = ch.code - '０'.code
                    ('0'.code + d).toChar()
                } else {
                    ch
                }
            )
        }
    }
}
