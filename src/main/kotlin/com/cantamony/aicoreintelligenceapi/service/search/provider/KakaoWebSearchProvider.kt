package com.cantamony.aicoreintelligenceapi.service.search.provider

import com.cantamony.aicoreintelligenceapi.config.SearchProperties
import com.cantamony.aicoreintelligenceapi.service.search.SearchCredentials
import com.cantamony.aicoreintelligenceapi.service.search.SearchProvider
import com.cantamony.aicoreintelligenceapi.service.search.SearchResultItem
import com.cantamony.aicoreintelligenceapi.service.search.SearchSource
import com.cantamony.aicoreintelligenceapi.service.search.secretFingerprint
import com.cantamony.aicoreintelligenceapi.service.search.truncateForLog
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import org.springframework.web.util.UriComponentsBuilder
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

/**
 * 카카오(다음) 웹문서 검색 API.
 * REST 키는 **요청 [SearchCredentials.kakaoRestApiKey]** 를 우선 사용하고, 없을 때만 서버 설정을 쓴다.
 * @see <a href="https://developers.kakao.com/docs/latest/ko/daum-search/dev-guide#search-doc">웹문서 검색</a>
 */
@Component
class KakaoWebSearchProvider(
    private val props: SearchProperties,
    @Qualifier("searchExternalWebClient") private val webClient: WebClient,
    private val objectMapper: ObjectMapper
) : SearchProvider {

    private val log = LoggerFactory.getLogger(javaClass)

    companion object {
        private const val DEFAULT_SIZE = 2
    }

    override fun search(query: String, credentials: SearchCredentials): Mono<List<SearchResultItem>> =
        searchWithSize(query, credentials, DEFAULT_SIZE)

    /**
     * @param size 카카오 웹문서 API `size` (1~30)
     */
    fun searchWithSize(
        query: String,
        credentials: SearchCredentials,
        size: Int
    ): Mono<List<SearchResultItem>> {
        if (!props.kakao.enabled) {
            log.debug("Search API [Kakao] skipped: disabled in config")
            return Mono.just(emptyList())
        }
        val restKey = (credentials.kakaoRestApiKey?.takeIf { it.isNotBlank() } ?: props.kakao.restApiKey).trim()
        val keyFromRequest = credentials.kakaoRestApiKey?.isNotBlank() == true
        if (restKey.isBlank()) {
            log.info(
                "Search API [Kakao] skipped: missing REST API key; restApiKeyOrigin={} restApiKeyFp={}",
                if (keyFromRequest) "REQUEST" else if (props.kakao.restApiKey.isNotBlank()) "SERVER_CONFIG" else "NONE",
                secretFingerprint(restKey)
            )
            return Mono.just(emptyList())
        }
        val q = query.trim()
        if (q.isEmpty()) {
            log.debug("Search API [Kakao] skipped: empty query")
            return Mono.just(emptyList())
        }
        log.info(
            "Search API [Kakao] request web search queryLength={} restApiKeyOrigin={} restApiKeyFp={} query=\"{}\"",
            q.length,
            if (keyFromRequest) "REQUEST" else "SERVER_CONFIG",
            secretFingerprint(restKey),
            truncateForLog(q)
        )
        val sz = size.coerceIn(1, 30)
        val uri = UriComponentsBuilder
            .fromUriString("https://dapi.kakao.com/v2/search/web")
            .queryParam("query", q)
            .queryParam("sort", "accuracy")
            .queryParam("size", sz)
            .build()
            .encode()
            .toUri()

        return webClient.get()
            .uri(uri)
            .header("Authorization", "KakaoAK $restKey")
            .retrieve()
            .bodyToMono(String::class.java)
            .map { body -> parseDocuments(body) }
            .doOnNext { items ->
                log.info(
                    "Search API [Kakao] response ok resultCount={} restApiKeyOrigin={} restApiKeyFp={}",
                    items.size,
                    if (keyFromRequest) "REQUEST" else "SERVER_CONFIG",
                    secretFingerprint(restKey)
                )
            }
            .onErrorResume(WebClientResponseException::class.java) { ex ->
                val bodySnippet = ex.responseBodyAsString.take(500)
                log.warn(
                    "Search API [Kakao] failed status={} body={}",
                    ex.statusCode.value(),
                    bodySnippet
                )
                Mono.just(emptyList())
            }
            .onErrorResume { e ->
                log.warn("Search API [Kakao] failed: {}", e.message)
                Mono.just(emptyList())
            }
            .subscribeOn(Schedulers.boundedElastic())
    }

    private fun parseDocuments(json: String): List<SearchResultItem> {
        val root: JsonNode = objectMapper.readTree(json)
        val docs = root.get("documents") ?: return emptyList()
        if (!docs.isArray) return emptyList()
        val out = ArrayList<SearchResultItem>()
        for (n in docs) {
            val title = stripHtml(n.path("title").asText(""))
            val url = n.path("url").asText("").trim()
            val contents = stripHtml(n.path("contents").asText(""))
            if (url.isNotBlank()) {
                out.add(
                    SearchResultItem(
                        title = title,
                        snippet = contents.ifBlank { "(카카오 웹문서)" },
                        url = url,
                        source = SearchSource.KAKAO
                    )
                )
            }
        }
        return out
    }

    private fun stripHtml(s: String): String =
        s.replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
}
