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
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientResponseException
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

/**
 * Ollama Cloud Web Search API (ollama.com).
 * @see <a href="https://docs.ollama.com/capabilities/web-search">Web search</a>
 */
@Component
class OllamaCloudWebSearchProvider(
    private val props: SearchProperties,
    @Qualifier("searchExternalWebClient") private val webClient: WebClient,
    private val objectMapper: ObjectMapper
) : SearchProvider {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun search(query: String, credentials: SearchCredentials): Mono<List<SearchResultItem>> {
        val cfg = props.ollamaCloudWeb
        if (!cfg.enabled) {
            log.debug("Search API [OllamaCloudWeb] skipped: disabled in config")
            return Mono.just(emptyList())
        }
        val apiKey = (credentials.ollamaApiKey?.takeIf { it.isNotBlank() } ?: cfg.apiKey).trim()
        val keyFromRequest = credentials.ollamaApiKey?.isNotBlank() == true
        if (apiKey.isBlank()) {
            log.info(
                "Search API [OllamaCloudWeb] skipped: missing API key; apiKeyOrigin={} apiKeyFp={}",
                if (keyFromRequest) "REQUEST" else if (cfg.apiKey.isNotBlank()) "SERVER_CONFIG" else "NONE",
                secretFingerprint(apiKey)
            )
            return Mono.just(emptyList())
        }
        val q = query.trim()
        if (q.isEmpty()) {
            log.debug("Search API [OllamaCloudWeb] skipped: empty query")
            return Mono.just(emptyList())
        }
        val maxResults = cfg.maxResults.coerceIn(1, 10).coerceAtMost(2)
        val base = cfg.baseUrl.trimEnd('/')
        val url = "$base/api/web_search"
        log.info(
            "Search API [OllamaCloudWeb] request POST url={} queryLength={} maxResults={} apiKeyOrigin={} apiKeyFp={} query=\"{}\"",
            url,
            q.length,
            maxResults,
            if (keyFromRequest) "REQUEST" else "SERVER_CONFIG",
            secretFingerprint(apiKey),
            truncateForLog(q)
        )
        val body = mapOf(
            "query" to q,
            "max_results" to maxResults
        )
        return webClient.post()
            .uri(url)
            .contentType(MediaType.APPLICATION_JSON)
            .header("Authorization", "Bearer $apiKey")
            .bodyValue(body)
            .retrieve()
            .bodyToMono(String::class.java)
            .map { parseResults(it) }
            .doOnNext { items ->
                log.info(
                    "Search API [OllamaCloudWeb] response ok resultCount={} apiKeyOrigin={} apiKeyFp={}",
                    items.size,
                    if (keyFromRequest) "REQUEST" else "SERVER_CONFIG",
                    secretFingerprint(apiKey)
                )
            }
            .onErrorResume(WebClientResponseException::class.java) { ex ->
                val bodySnippet = ex.responseBodyAsString.take(500)
                log.warn(
                    "Search API [OllamaCloudWeb] failed status={} body={}",
                    ex.statusCode.value(),
                    bodySnippet
                )
                Mono.just(emptyList())
            }
            .onErrorResume { e ->
                log.warn("Search API [OllamaCloudWeb] failed: {}", e.message)
                Mono.just(emptyList())
            }
            .subscribeOn(Schedulers.boundedElastic())
    }

    private fun parseResults(json: String): List<SearchResultItem> {
        val root: JsonNode = objectMapper.readTree(json)
        val results = root.get("results") ?: return emptyList()
        if (!results.isArray) return emptyList()
        val out = ArrayList<SearchResultItem>()
        for (n in results) {
            val title = n.path("title").asText("").trim()
            val url = n.path("url").asText("").trim()
            val content = n.path("content").asText("").trim()
            if (url.isNotBlank()) {
                out.add(
                    SearchResultItem(
                        title = title,
                        snippet = content.ifBlank { "(Ollama web search)" },
                        url = url,
                        source = SearchSource.OLLAMA_CLOUD_WEB
                    )
                )
            }
        }
        return out
    }
}
