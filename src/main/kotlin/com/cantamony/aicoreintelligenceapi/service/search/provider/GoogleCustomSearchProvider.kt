package com.cantamony.aicoreintelligenceapi.service.search.provider

import com.cantamony.aicoreintelligenceapi.config.SearchProperties
import com.cantamony.aicoreintelligenceapi.service.search.SearchCredentials
import com.cantamony.aicoreintelligenceapi.service.search.SearchProvider
import com.cantamony.aicoreintelligenceapi.service.search.semiPublicId
import com.cantamony.aicoreintelligenceapi.service.search.secretFingerprint
import com.cantamony.aicoreintelligenceapi.service.search.truncateForLog
import com.cantamony.aicoreintelligenceapi.service.search.SearchResultItem
import com.cantamony.aicoreintelligenceapi.service.search.SearchSource
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.util.UriComponentsBuilder
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

/**
 * Google Custom Search JSON API.
 * @see <a href="https://developers.google.com/custom-search/v1/overview">Custom Search API</a>
 */
@Component
class GoogleCustomSearchProvider(
    private val props: SearchProperties,
    @Qualifier("searchExternalWebClient") private val webClient: WebClient,
    private val objectMapper: ObjectMapper
) : SearchProvider {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun search(query: String, credentials: SearchCredentials): Mono<List<SearchResultItem>> {
        val key = (credentials.googleApiKey?.takeIf { it.isNotBlank() } ?: props.google.apiKey).trim()
        val cx = (credentials.googleCx?.takeIf { it.isNotBlank() } ?: props.google.cx).trim()
        if (key.isBlank() || cx.isBlank()) {
            log.info(
                "Search API [Google] skipped: missing api key or cx; apiKeyOrigin={} apiKeyFp={} cxOrigin={} cxId={}",
                if (credentials.googleApiKey?.isNotBlank() == true) "REQUEST" else if (props.google.apiKey.isNotBlank()) "SERVER_CONFIG" else "NONE",
                secretFingerprint(key),
                if (credentials.googleCx?.isNotBlank() == true) "REQUEST" else if (props.google.cx.isNotBlank()) "SERVER_CONFIG" else "NONE",
                semiPublicId(cx)
            )
            return Mono.just(emptyList())
        }
        val q = query.trim()
        if (q.isEmpty()) {
            log.debug("Search API [Google] skipped: empty query")
            return Mono.just(emptyList())
        }
        val keyFromRequest = credentials.googleApiKey?.isNotBlank() == true
        val cxFromRequest = credentials.googleCx?.isNotBlank() == true
        log.info(
            "Search API [Google] request Custom Search JSON api queryLength={} apiKeyOrigin={} apiKeyFp={} cxOrigin={} cxId={} query=\"{}\"",
            q.length,
            if (keyFromRequest) "REQUEST" else "SERVER_CONFIG",
            secretFingerprint(key),
            if (cxFromRequest) "REQUEST" else "SERVER_CONFIG",
            semiPublicId(cx),
            truncateForLog(q)
        )
        val uri = UriComponentsBuilder.fromUriString("https://www.googleapis.com/customsearch/v1")
            .queryParam("key", key)
            .queryParam("cx", cx)
            .queryParam("q", q)
            .queryParam("num", 2)
            .build()
            .encode()
            .toUri()

        return webClient.get()
            .uri(uri)
            .retrieve()
            .bodyToMono(String::class.java)
            .map { body -> parseItems(body) }
            .doOnNext { items ->
                log.info(
                    "Search API [Google] response ok resultCount={} apiKeyOrigin={} apiKeyFp={} cxOrigin={} cxId={}",
                    items.size,
                    if (keyFromRequest) "REQUEST" else "SERVER_CONFIG",
                    secretFingerprint(key),
                    if (cxFromRequest) "REQUEST" else "SERVER_CONFIG",
                    semiPublicId(cx)
                )
            }
            .onErrorResume(WebClientResponseException::class.java) { ex ->
                val hint = when (ex.statusCode.value()) {
                    400 -> " — Cloud Console에서 Custom Search API 활성화·API 키·cx(검색엔진 ID) 확인. 키 제한이 'HTTP 리퍼러'만이면 서버 호출 시 실패할 수 있음."
                    403 -> " — API 키 제한 또는 일일 할당 확인."
                    else -> ""
                }
                val bodySnippet = ex.responseBodyAsString.take(500)
                log.warn(
                    "Google Custom Search failed: status={} message={} body={}{}",
                    ex.statusCode.value(),
                    ex.message,
                    bodySnippet,
                    hint
                )
                Mono.just(emptyList())
            }
            .onErrorResume { e ->
                log.warn("Google Custom Search failed: {}", e.message)
                Mono.just(emptyList())
            }
            .subscribeOn(Schedulers.boundedElastic())
    }

    private fun parseItems(json: String): List<SearchResultItem> {
        val root: JsonNode = objectMapper.readTree(json)
        val items = root.get("items") ?: return emptyList()
        if (!items.isArray) return emptyList()
        val out = ArrayList<SearchResultItem>(items.size())
        for (n in items) {
            val title = n.textOrEmpty("title")
            val link = n.textOrEmpty("link")
            val snippet = n.textOrEmpty("snippet")
            if (link.isNotBlank()) {
                out.add(SearchResultItem(title = title, snippet = snippet, url = link, source = SearchSource.GOOGLE))
            }
        }
        return out
    }

    private fun JsonNode.textOrEmpty(field: String): String =
        this.get(field)?.asText()?.trim() ?: ""
}
