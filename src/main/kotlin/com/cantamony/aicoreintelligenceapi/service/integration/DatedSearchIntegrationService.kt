package com.cantamony.aicoreintelligenceapi.service.integration

import com.cantamony.aicoreintelligenceapi.config.IntegrationV2Properties
import com.cantamony.aicoreintelligenceapi.service.chat.support.OllamaOptionsFactory
import com.cantamony.aicoreintelligenceapi.service.search.SearchResultArticleFetcher
import com.cantamony.aicoreintelligenceapi.service.search.SearchResultItem
import com.cantamony.aicoreintelligenceapi.service.search.SearchService
import com.cantamony.aicoreintelligenceapi.service.search.SnowiiRagComposer
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.model.ChatModel
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@Service
class DatedSearchIntegrationService(
    chatModel: ChatModel,
    private val ollamaOptionsFactory: OllamaOptionsFactory,
    private val objectMapper: ObjectMapper,
    private val searchService: SearchService,
    private val snowiiRagComposer: SnowiiRagComposer,
    private val searchResultArticleFetcher: SearchResultArticleFetcher,
    private val integrationV2Properties: IntegrationV2Properties
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val client = ChatClient.builder(chatModel)
        .defaultSystem(
            """
            You extract whether the user specified a concrete calendar date and build a web search query.
            Output ONLY valid JSON. No markdown fences.
            Schema:
            {"hasSpecificDate":true|false,"normalizedDate":"YYYY-MM-DD"|null,"searchQuery":"string","userGuidance":"string or null"}
            Rules:
            - Use the provided current time (zone Asia/Seoul) to resolve all dates.
            - A "specific day" can be expressed in many ways:
              * Absolute 연월일: e.g. 2026-04-06, 2026/4/6, 2026.4.6, 2026-4-6, "2026년 4월 6일", "2026년 04월 06일" (always map to one YYYY-MM-DD).
              * Relative single-day: 어제, 그제, 오늘, 내일, 모레, and clear weekdays like "이번 주 월요일" only if they resolve to exactly one calendar date from the current time.
            - If the user gives month/day without year (e.g. "4월 5일"), use the calendar year that makes the date closest to "today" in Asia/Seoul (typically current year, or previous/next year if needed).
            - normalizedDate MUST always be ASCII YYYY-MM-DD when hasSpecificDate is true.
            - If the message contains ANY of: 그제, 어제, 오늘, 내일, 모레 (as a word), you MUST set hasSpecificDate to true and normalizedDate to the resolved YYYY-MM-DD.
            - If the user did NOT express a specific day (only vague "recently", "lately", etc.), set hasSpecificDate to false, normalizedDate to null, searchQuery to null, and userGuidance to a detailed explanation in Korean for the end user (see below).
            - When hasSpecificDate is true, set userGuidance to null.
            - searchQuery: concise Korean or mixed query including date context and the topic to search (only when hasSpecificDate is true).
            - userGuidance (only when hasSpecificDate is false): Write at least 4 sentences in polite Korean. Explain (1) why this API needs an identifiable single calendar day, (2) what expressions work (연월일 in digits/slashes/dots/Korean, and resolvable relatives like 오늘/어제/내일), (3) what fails (e.g. 최근/요즘 only), (4) one or two concrete example messages the user can copy. Do not apologize excessively; be clear and actionable.
            """.trimIndent()
        )
        .build()

    fun search(userMessage: String): Mono<DatedSearchResponseDto> =
        parseDateGate(userMessage).flatMap { gate: DateGateLlmResult ->
            val zone = ZoneId.of(integrationV2Properties.zoneId)
            val canonicalFromLlm = DatedSearchDateNormalizer.toIsoDateOrNull(gate.normalizedDate)
            val llmDateOk = gate.hasSpecificDate && canonicalFromLlm != null
            val heuristicDate: LocalDate? = DatedSearchRelativeDateResolver.resolve(userMessage, zone)
            val resolvedIso: String? = when {
                llmDateOk -> canonicalFromLlm
                heuristicDate != null -> heuristicDate.toString()
                else -> null
            }
            if (resolvedIso == null) {
                return@flatMap Mono.just(
                    DatedSearchResponseDto(
                        success = false,
                        code = "DATE_REQUIRED",
                        message = messageForMissingOrInvalidDate(gate)
                    )
                )
            }
            if (!llmDateOk && heuristicDate != null) {
                log.info("Dated search: using rule-based relative date (LLM did not return a valid date)")
            }
            val q = resolveSearchQuery(userMessage, resolvedIso, gate, llmDateOk)
            if (q.isBlank()) {
                return@flatMap Mono.just(
                    DatedSearchResponseDto(
                        success = false,
                        code = "DATE_REQUIRED",
                        message = messageForEmptySearchQuery(gate, resolvedIso)
                    )
                )
            }
            val normalized = resolvedIso
            searchService.searchNaverAndKakaoOnly(
                q,
                integrationV2Properties.searchCredentialsForV2(),
                perEngine = integrationV2Properties.datedSearch.perEngineResults
            )
                .flatMap { items ->
                    searchResultArticleFetcher.fetchBodiesForItems(items)
                        .flatMap { bodies ->
                            Mono.zip(
                                snowiiRagComposer.summarizeSearchResults(q, items, targetDateIso = normalized),
                                snowiiRagComposer.analyzeDatedSearch(
                                    userMessage,
                                    normalized,
                                    q,
                                    items,
                                    bodies
                                )
                            ) { summary, analysis ->
                                DatedSearchResponseDto(
                                    success = true,
                                    normalizedDate = normalized,
                                    searchQuery = q,
                                    summary = summary,
                                    analysis = analysis,
                                    contentMessage = combinedContentMessage(summary, analysis),
                                    sources = items.map { it.toSource() }
                                )
                            }
                        }
                }
                .onErrorResume { t ->
                    log.warn("Dated search pipeline failed", t)
                    Mono.error(
                        ResponseStatusException(
                            HttpStatus.BAD_GATEWAY,
                            "검색 또는 요약 처리에 실패했습니다: ${t.message ?: t.javaClass.simpleName}"
                        )
                    )
                }
        }

    /**
     * LLM이 날짜·검색어를 모두 주면 그 검색어를 쓰고, 아니면 `YYYY-MM-DD` + 상대어 제거한 주제로 검색 쿼리를 만든다.
     */
    private fun resolveSearchQuery(
        userMessage: String,
        resolvedIso: String,
        gate: DateGateLlmResult,
        llmDateOk: Boolean
    ): String {
        val sq = gate.searchQuery?.trim().orEmpty()
        if (llmDateOk && sq.isNotEmpty()) return sq
        val stripped = DatedSearchRelativeDateResolver.stripRelativeKeywords(userMessage).trim()
        return if (stripped.isEmpty()) {
            "$resolvedIso ${userMessage.trim()}".trim()
        } else {
            "$resolvedIso $stripped".trim()
        }
    }

    private fun combinedContentMessage(summary: String, analysis: String): String? {
        val s = summary.trim()
        val a = analysis.trim()
        if (s.isEmpty() && a.isEmpty()) return null
        if (s.isEmpty()) return a
        if (a.isEmpty()) return s
        return "$s\n\n---\n\n$a"
    }

    private fun SearchResultItem.toSource() = DatedSourceDto(
        title = title,
        url = url,
        source = source.name,
        snippet = snippet
    )

    private fun parseDateGate(userMessage: String): Mono<DateGateLlmResult> =
        Mono.fromCallable {
            val zone = ZoneId.of(integrationV2Properties.zoneId)
            val now = ZonedDateTime.now(zone)
            val nowStr = now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            val prompt = """
                Current time (zone=${integrationV2Properties.zoneId}): $nowStr

                User message:
                $userMessage
            """.trimIndent()

            val raw = client.prompt()
                .user(prompt)
                .options(ollamaOptionsFactory.intentRouterOptions(0.1))
                .call()
                .content()
                ?.trim()
                .orEmpty()
            val json = stripMarkdownFence(raw)
            try {
                objectMapper.readValue(json, DateGateLlmResult::class.java)
            } catch (e: Exception) {
                log.warn("Date gate JSON parse failed: {}", e.message)
                DateGateLlmResult(
                    hasSpecificDate = false,
                    normalizedDate = null,
                    searchQuery = null,
                    userGuidance = null
                )
            }
        }.subscribeOn(Schedulers.boundedElastic())
            .onErrorResume { t ->
                log.warn("Date gate LLM failed", t)
                Mono.just(
                    DateGateLlmResult(
                        hasSpecificDate = false,
                        normalizedDate = null,
                        searchQuery = null,
                        userGuidance = null
                    )
                )
            }

    private fun stripMarkdownFence(text: String): String {
        var t = text.trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```json").removePrefix("```").trim()
            val end = t.lastIndexOf("```")
            if (end >= 0) t = t.substring(0, end).trim()
        }
        return t
    }

    /**
     * 날짜 미식별 시: LLM이 준 [DateGateLlmResult.userGuidance]가 충분하면 우선, 아니면 상세 기본 안내.
     */
    private fun messageForMissingOrInvalidDate(gate: DateGateLlmResult): String {
        val g = gate.userGuidance?.trim().orEmpty()
        if (g.length >= DATE_GUIDANCE_MIN_CHARS) return g
        return buildString {
            if (g.isNotEmpty()) {
                appendLine(g)
                appendLine()
            }
            append(DATE_REQUIRED_FALLBACK_DETAIL)
        }
    }

    /**
     * 날짜는 있으나 검색 쿼리가 비어 있는 예외 케이스.
     */
    private fun messageForEmptySearchQuery(gate: DateGateLlmResult, resolvedDate: String): String {
        val g = gate.userGuidance?.trim().orEmpty()
        val head = if (g.length >= DATE_GUIDANCE_MIN_CHARS) {
            g
        } else {
            buildString {
                if (g.isNotEmpty()) {
                    appendLine(g)
                    appendLine()
                }
                append(
                    """
                    날짜는 «$resolvedDate»로 인식되었으나, 검색에 쓸 주제·키워드가 비어 있어 요청을 완료할 수 없습니다.
                    메시지에 알고 싶은 주제(예: 국내 뉴스, 특정 사건 이름, 종목명)를 함께 적어 주세요.
                    """.trimIndent()
                )
            }
        }
        return buildString {
            appendLine(head)
            appendLine()
            append(SEARCH_QUERY_EMPTY_HINT)
        }
    }

    companion object {
        /** LLM 안내가 이 길이 이상이면 단독 사용 가능한 수준으로 본다 */
        private const val DATE_GUIDANCE_MIN_CHARS = 80

        private val DATE_REQUIRED_FALLBACK_DETAIL = """
            이 API(`/api/v2/search/dated`)는 사용자 메시지 안에서 하루가 특정되는 달력 날짜를 찾을 수 있을 때만 웹 검색과 요약을 수행합니다.

            • 잘 인식되는 예 (연월일): «2026-04-06», «2026/4/6», «2026.4.6», «2026년 4월 6일», «2026년 04월 06일» 등 하루가 드러나는 표기.
            • 잘 인식되는 예 (상대): «어제», «그제», «오늘», «내일», «모레»처럼 현재 시각(Asia/Seoul) 기준으로 어떤 하루인지 정해지는 표현.
            • 월·일만 있는 경우(예: «4월 5일 뉴스»)도 통상 올해 기준으로 해석해 하루를 정할 수 있으면 허용됩니다.
            • 잘 인식되지 않는 예: «최근», «요즘», «며칠 전», «작년쯤»처럼 하루가 특정되지 않는 표현만 있는 경우.

            다시 요청할 때는 날짜와 알고 싶은 주제를 함께 넣어 주세요. 예: «2026-04-06 한국 주요 뉴스», «2026/3/1 증시», «내일 날씨 요약».
        """.trimIndent()

        private val SEARCH_QUERY_EMPTY_HINT = """
            예: «2026-04-06 한국 뉴스»처럼 날짜 표현과 검색 주제(키워드)를 한 메시지에 적어 주세요.
        """.trimIndent()
    }
}

@JsonIgnoreProperties(ignoreUnknown = true)
data class DateGateLlmResult(
    val hasSpecificDate: Boolean = false,
    val normalizedDate: String? = null,
    val searchQuery: String? = null,
    /** hasSpecificDate가 false일 때 LLM이 생성하는 사용자 안내(한국어). 성공 시에는 null */
    val userGuidance: String? = null
)

data class DatedSourceDto(
    val title: String,
    val url: String,
    val source: String,
    val snippet: String? = null
)

data class DatedSearchResponseDto(
    val success: Boolean,
    val normalizedDate: String? = null,
    val searchQuery: String? = null,
    /** 검색 스니펫·제목 기반 한국어 불릿 요약 */
    val summary: String? = null,
    /** 동일 근거를 바탕으로 한 서술형 AI 종합 분석(사용자 안내 메시지 형태) */
    val analysis: String? = null,
    /** [summary]와 [analysis]를 하나의 문자열로 이어 붙인 값(클라이언트 단일 표시용) */
    val contentMessage: String? = null,
    val sources: List<DatedSourceDto>? = null,
    val code: String? = null,
    val message: String? = null
)
