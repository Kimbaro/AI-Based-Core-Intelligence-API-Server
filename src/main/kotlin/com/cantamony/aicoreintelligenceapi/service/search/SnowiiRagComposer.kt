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

    fun summarizeSearchResults(query: String, items: List<SearchResultItem>): Mono<String> {
        if (items.isEmpty()) {
            log.info("SnowiiRAG: step=summarize skipped (no items)")
            return Mono.just("")
        }
        val ctx = SearchRagContextFormatter.build(items)
        log.info(
            "SnowiiRAG: step=summarize start itemCount={} contextChars={} queryLen={}",
            items.size,
            ctx.length,
            query.length
        )
        val prompt = """
            다음은 웹 검색 결과입니다. 사용자 질문에 맞게 핵심만 3~7개 불릿으로 한국어로 요약하세요.
            불필요한 말은 넣지 마세요.

            질문: $query

            검색 결과:
            $ctx
            """.trimIndent()

        return Mono.fromCallable {
            val out = client.prompt()
                .user(prompt)
                .options(ollamaOptionsFactory.searchSummarizeOptions())
                .call()
                .content()
                ?.trim()
                ?: ""
            log.info("SnowiiRAG: step=summarize done summaryChars={}", out.length)
            out
        }.subscribeOn(Schedulers.boundedElastic())
    }

    companion object {
        const val NO_SEARCH_RESULTS_NOTICE =
            "검색 결과가 없으나 기존 지식을 바탕으로 답변합니다."

        fun ragSystemSupplement(): String = """
            [실시간 검색 RAG 모드]
            - 아래에 제공된 [검색 요약]과 [출처 URL]만 사실 근거로 사용하세요.
            - 검색 요약에 없는 사실은 지어내지 말고, 모르면 모른다고 하거나 추가 정보를 요청하세요.
            - 답변에 참고한 정보가 있으면 문장 끝이나 불릿에 (출처: URL) 형태로 명시하세요.
            """.trimIndent()
    }
}
