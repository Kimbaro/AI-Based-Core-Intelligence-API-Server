package com.cantamony.aicoreintelligenceapi.service.search

import com.cantamony.aicoreintelligenceapi.service.chat.support.OllamaOptionsFactory
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.model.ChatModel
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

@Component
class SnowiiRagComposer(
    chatModel: ChatModel,
    private val ollamaOptionsFactory: OllamaOptionsFactory
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val client = ChatClient.builder(chatModel).build()

    /**
     * @param targetDateIso 날짜 지정 검색(`/api/v2/search/dated`)일 때 `YYYY-MM-DD` — 스니펫 시점 선별에 사용
     */
    fun summarizeSearchResults(
        query: String,
        items: List<SearchResultItem>,
        targetDateIso: String? = null
    ): Mono<String> {
        if (items.isEmpty()) {
            log.info("SnowiiRAG: step=summarize skipped (no items)")
            return Mono.just("")
        }
        val ctx = SearchRagContextFormatter.build(items)
        log.info(
            "SnowiiRAG: step=summarize start itemCount={} contextChars={} queryLen={} targetDateIso={}",
            items.size,
            ctx.length,
            query.length,
            targetDateIso ?: "-"
        )
        val dateBlock = if (targetDateIso != null) {
            """

            [목표 기준일] $targetDateIso
            이 날·이 질문과 직접 관련 없거나, 다른 연도·다른 사건만 다룬 스니펫은 요약에서 제외하세요.
            """.trimIndent()
        } else {
            ""
        }
        val prompt = """
            다음은 웹 검색 결과입니다. 사용자 질문에 맞게 핵심만 3~7개 불릿으로 한국어로 요약하세요.
            불필요한 말은 넣지 마세요.

            $ACCURACY_RULES_KO
            $dateBlock

            질문: $query

            검색 결과:
            $ctx
            """.trimIndent()

        return Mono.fromCallable {
            val out = client.prompt()
                .user(prompt)
                .options(ollamaOptionsFactory.searchAccuracySummarizeOptions())
                .call()
                .content()
                ?.trim()
                ?: ""
            log.info("SnowiiRAG: step=summarize done summaryChars={}", out.length)
            out
        }.subscribeOn(Schedulers.boundedElastic())
    }

    /**
     * 날짜 기반 검색 파이프라인용: 검색 결과(제목·스니펫·URL)를 근거로 사용자 질문에 대한 종합 분석 문단을 생성한다.
     */
    fun analyzeDatedSearch(
        userMessage: String,
        normalizedDate: String,
        searchQuery: String,
        items: List<SearchResultItem>,
        articleTextByUrl: Map<String, String> = emptyMap()
    ): Mono<String> {
        if (items.isEmpty()) {
            log.info("SnowiiRAG: step=analyzeDated skipped (no items)")
            return Mono.just("")
        }
        val hasBodies = articleTextByUrl.isNotEmpty()
        val ctx = if (hasBodies) {
            SearchRagContextFormatter.buildForAnalysisWithOptionalBodies(items, articleTextByUrl)
        } else {
            SearchRagContextFormatter.build(items)
        }
        log.info(
            "SnowiiRAG: step=analyzeDated start itemCount={} contextChars={} hasArticleBodies={}",
            items.size,
            ctx.length,
            hasBodies
        )
        val evidenceNote = if (hasBodies) {
            """
            [본문 발췌]로 표시된 구간은 해당 페이지에서 추출한 텍스트이며 일부만 포함될 수 있습니다.
            [스니펫만] 항목은 검색 엔진 스니펫만 사용합니다. 본문이 있으면 본문을 우선 근거로 하세요.
            """.trimIndent()
        } else {
            "근거는 제목·스니펫·URL 수준입니다(페이지 본문 미수집)."
        }
        val prompt = """
            아래는 특정 날짜($normalizedDate)와 사용자 질문을 바탕으로 한 웹 검색·기사 근거 자료입니다(가능하면 페이지 본문 발췌 포함).
            제공된 정보만 근거로, 사용자 질문에 대한 **종합 분석**을 한국어로 작성하세요.
            - 출력은 사용자에게 **그대로 보여줄 수 있는 하나의 안내 메시지**처럼 완결되게 쓰세요(인사말은 생략 가능).
            - 근거에 없는 사실은 추측하거나 지어내지 마세요.
            - 2~5문단 정도로 읽기 쉽게 정리하고, 맥락을 연결해 설명하세요.
            - 불릿 목록이 아니라 서술형 본문으로 쓰세요.
            - 기준일 $normalizedDate 와 무관하거나, 명백히 과거 다른 시기·오래된 통계만 전제로 한 출처는 분석에서 쓰지 말거나 한계를 명시하세요.

            $ACCURACY_RULES_KO

            $evidenceNote

            사용자 질문: $userMessage
            정규화된 날짜: $normalizedDate
            검색 쿼리: $searchQuery

            근거 자료:
            $ctx
            """.trimIndent()

        return Mono.fromCallable {
            val out = client.prompt()
                .user(prompt)
                .options(ollamaOptionsFactory.searchAccuracySummarizeOptions())
                .call()
                .content()
                ?.trim()
                ?: ""
            log.info("SnowiiRAG: step=analyzeDated done analysisChars={}", out.length)
            out
        }.subscribeOn(Schedulers.boundedElastic())
    }

    companion object {
        const val NO_SEARCH_RESULTS_NOTICE =
            "검색 결과가 없으나 기존 지식을 바탕으로 답변합니다."

        private val ACCURACY_RULES_KO = """
            [정확도·시점 — 최우선]
            - 스니펫·제목끼리 사실이 충돌하면 질문과 가장 잘 맞고 시점이 분명한 근거만 사용하세요.
            - 오래된 통계·과거 사건·예전 정책을 현재 사실처럼 서술하지 마세요. 시점이 불명확하면 그렇게 밝히세요.
            - 출처에 없는 추측·보완은 하지 마세요.
            """.trimIndent()

        fun ragSystemSupplement(): String = """
            [실시간 검색 RAG 모드]
            - 아래에 제공된 [검색 요약]과 [출처 URL]만 사실 근거로 사용하세요.
            - 검색 요약에 없는 사실은 지어내지 말고, 모르면 모른다고 하거나 추가 정보를 요청하세요.
            - 답변에 참고한 정보가 있으면 문장 끝이나 불릿에 (출처: URL) 형태로 명시하세요.
            - 정확도를 최우선: 출처 간 시점·수치가 충돌하면 최신·질문과 맞는 근거만 쓰고, 오래된 통계를 현재처럼 말하지 마세요.
            """.trimIndent()
    }
}
