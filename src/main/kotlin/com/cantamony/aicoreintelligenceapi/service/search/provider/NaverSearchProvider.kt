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
import java.util.regex.Pattern

/**
 * Naver 검색 API (blog / news / webkr 중 설정).
 */
@Component
class NaverSearchProvider(
    private val props: SearchProperties,
    @Qualifier("searchExternalWebClient") private val webClient: WebClient,
    private val objectMapper: ObjectMapper
) : SearchProvider {

    private val log = LoggerFactory.getLogger(javaClass)
    private val htmlTag = Pattern.compile("<[^>]+>")

    companion object {
        private const val DEFAULT_DISPLAY = 2
    }

    override fun search(query: String, credentials: SearchCredentials): Mono<List<SearchResultItem>> =
        searchWithDisplay(query, credentials, DEFAULT_DISPLAY)

    /**
     * @param display 네이버 API `display` (1~100)
     */
    fun searchWithDisplay(
        query: String,
        credentials: SearchCredentials,
        display: Int
    ): Mono<List<SearchResultItem>> {
        val id = credentials.naverClientId?.takeIf { it.isNotBlank() } ?: props.naver.clientId
        val secret = credentials.naverClientSecret?.takeIf { it.isNotBlank() } ?: props.naver.clientSecret
        if (id.isBlank() || secret.isBlank()) {
            log.info(
                "Search API [Naver] skipped: missing client id or secret; clientIdOrigin={} clientId={} clientSecretOrigin={} clientSecretFp={}",
                if (credentials.naverClientId?.isNotBlank() == true) "REQUEST" else if (props.naver.clientId.isNotBlank()) "SERVER_CONFIG" else "NONE",
                semiPublicId(id),
                if (credentials.naverClientSecret?.isNotBlank() == true) "REQUEST" else if (props.naver.clientSecret.isNotBlank()) "SERVER_CONFIG" else "NONE",
                secretFingerprint(secret)
            )
            return Mono.just(emptyList())
        }
        val kind = (credentials.naverKind?.takeIf { it.isNotBlank() } ?: props.naver.kind).lowercase().trim()
        val path = when (kind) {
            "blog" -> "blog"
            "news" -> "news"
            else -> "webkr"
        }
        val q = query.trim()
        if (q.isEmpty()) {
            log.debug("Search API [Naver] skipped: empty query")
            return Mono.just(emptyList())
        }
        val idFromRequest = credentials.naverClientId?.isNotBlank() == true
        val secretFromRequest = credentials.naverClientSecret?.isNotBlank() == true
        log.info(
            "Search API [Naver] request openapi search type={} queryLength={} clientIdOrigin={} clientId={} clientSecretOrigin={} clientSecretFp={} query=\"{}\"",
            path,
            q.length,
            if (idFromRequest) "REQUEST" else "SERVER_CONFIG",
            semiPublicId(id),
            if (secretFromRequest) "REQUEST" else "SERVER_CONFIG",
            secretFingerprint(secret),
            truncateForLog(q)
        )
        val disp = display.coerceIn(1, 100)
        val uri = UriComponentsBuilder
            .fromUriString("https://openapi.naver.com/v1/search/$path.json")
            .queryParam("query", q)
            .queryParam("display", disp)
            .queryParam("sort", "date")
            .build()
            .encode()
            .toUri()

        return webClient.get()
            .uri(uri)
            .header("X-Naver-Client-Id", id)
            .header("X-Naver-Client-Secret", secret)
            .retrieve()
            .bodyToMono(String::class.java)
            .map { body -> parseItems(body) }
            .doOnNext { items ->
                log.info(
                    "Search API [Naver] response ok resultCount={} clientIdOrigin={} clientId={} clientSecretOrigin={} clientSecretFp={}",
                    items.size,
                    if (idFromRequest) "REQUEST" else "SERVER_CONFIG",
                    semiPublicId(id),
                    if (secretFromRequest) "REQUEST" else "SERVER_CONFIG",
                    secretFingerprint(secret)
                )
            }
            .onErrorResume(WebClientResponseException::class.java) { ex ->
                val bodySnippet = ex.responseBodyAsString.take(500)
                log.warn(
                    "Search API [Naver] failed status={} body={}",
                    ex.statusCode.value(),
                    bodySnippet
                )
                Mono.just(emptyList())
            }
            .onErrorResume { e ->
                log.warn("Search API [Naver] failed: {}", e.message)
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
            val title = stripHtml(n.textOrEmpty("title"))
            val link = n.textOrEmpty("link")
            val desc = stripHtml(n.textOrEmpty("description"))
            if (link.isNotBlank()) {
                out.add(SearchResultItem(title = title, snippet = desc, url = link, source = SearchSource.NAVER))
            }
        }
        return out
    }

    private fun stripHtml(s: String): String =
        htmlTag.matcher(s).replaceAll(" ").trim().replace(Regex("\\s+"), " ")

    private fun JsonNode.textOrEmpty(field: String): String =
        this.get(field)?.asText()?.trim() ?: ""
}
