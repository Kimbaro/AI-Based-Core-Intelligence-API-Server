package com.cantamony.aicoreintelligenceapi.service.search.provider

import com.cantamony.aicoreintelligenceapi.config.SearchProperties
import com.cantamony.aicoreintelligenceapi.service.search.SearchCredentials
import com.cantamony.aicoreintelligenceapi.service.search.SearchProvider
import com.cantamony.aicoreintelligenceapi.service.search.SearchResultItem
import com.cantamony.aicoreintelligenceapi.service.search.SearchSource
import com.cantamony.aicoreintelligenceapi.service.search.truncateForLog
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.util.UriComponentsBuilder
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

/**
 * Ollama "웹 보조" 축: 한국어 위키백과 **MediaWiki Core REST API** 검색으로 보조 출처를 수집한다.
 *
 * 검색: `{wikipediaSiteBase}/w/rest.php/v1/search/page` ([REST API](https://www.mediawiki.org/wiki/API:REST_API)).
 * 동일 프로젝트의 페이지 요약 등은 `{wikipediaSiteBase}/api/rest_v1/` 하위(예: `page/summary/{title}`)를 쓸 수 있다
 * — [ko.wikipedia REST 연습장](https://ko.wikipedia.org/api/rest_v1/).
 */
@Component
class OllamaWebSearchProvider(
    private val props: SearchProperties,
    @Qualifier("searchExternalWebClient") private val webClient: WebClient,
    private val objectMapper: ObjectMapper
) : SearchProvider {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun search(query: String, @Suppress("UNUSED_PARAMETER") credentials: SearchCredentials): Mono<List<SearchResultItem>> {
        if (!props.ollamaWeb.enabled || !props.ollamaWeb.useWikipediaAssist) {
            log.debug("Search API [OllamaWeb/Wikipedia] skipped: disabled in config")
            return Mono.just(emptyList())
        }
        val q = query.trim()
        if (q.isEmpty()) {
            log.debug("Search API [OllamaWeb/Wikipedia] skipped: empty query")
            return Mono.just(emptyList())
        }
        val siteBase = props.ollamaWeb.wikipediaSiteBase.trimEnd('/')
        log.info(
            "Search API [OllamaWeb/Wikipedia] request Core REST search/page base={} queryLength={} auth=public_api(searchKeys_ignored) query=\"{}\"",
            siteBase,
            q.length,
            truncateForLog(q)
        )
        val uri = UriComponentsBuilder
            .fromUriString("$siteBase/w/rest.php/v1/search/page")
            .queryParam("q", q)
            .queryParam("limit", 2)
            .build()
            .encode()
            .toUri()

        return webClient.get()
            .uri(uri)
            .retrieve()
            .bodyToMono(String::class.java)
            .map { body -> parseRestSearch(siteBase, body) }
            .doOnNext { items ->
                log.info(
                    "Search API [OllamaWeb/Wikipedia] response ok resultCount={} auth=public_api siteBase={}",
                    items.size,
                    siteBase
                )
            }
            .onErrorResume { e ->
                log.warn("Search API [OllamaWeb/Wikipedia] failed: {}", e.message)
                Mono.just(emptyList())
            }
            .subscribeOn(Schedulers.boundedElastic())
    }

    private fun parseRestSearch(siteBase: String, json: String): List<SearchResultItem> {
        val root: JsonNode = objectMapper.readTree(json)
        val pages = root.get("pages") ?: return emptyList()
        if (!pages.isArray) return emptyList()
        val out = ArrayList<SearchResultItem>()
        for (n in pages) {
            val title = n.path("title").asText("").trim()
            if (title.isEmpty()) continue
            val key = n.path("key").asText("").trim().ifBlank { title }
            val description = n.path("description").asText("").trim()
            val excerptHtml = n.path("excerpt").asText("")
            val excerptPlain = stripHtml(excerptHtml).trim()
            val snippet = description.ifBlank { excerptPlain }.ifBlank { "(위키백과)" }
            val url = wikiArticleUrl(siteBase, key)
            out.add(
                SearchResultItem(
                    title = title,
                    snippet = snippet,
                    url = url,
                    source = SearchSource.OLLAMA_WEB
                )
            )
        }
        return out
    }

    private fun wikiArticleUrl(siteBase: String, keyForPath: String): String =
        UriComponentsBuilder.fromUriString(siteBase)
            .path("/wiki/{title}")
            .buildAndExpand(mapOf("title" to keyForPath.replace(' ', '_')))
            .encode()
            .toUri()
            .toASCIIString()

    private fun stripHtml(s: String): String =
        s.replace(Regex("<[^>]+>"), "").replace(Regex("\\s+"), " ").trim()
}
