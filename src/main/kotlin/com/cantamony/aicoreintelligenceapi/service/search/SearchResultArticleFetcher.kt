package com.cantamony.aicoreintelligenceapi.service.search

import com.cantamony.aicoreintelligenceapi.config.IntegrationV2Properties
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.net.URI
import java.time.Duration

/**
 * 검색 결과 URL에 HTTP GET으로 접근해 HTML 본문을 추출한다.
 * 페이월·봇 차단·타임아웃 시 해당 URL은 빈 문자열로 두고 스니펫만 쓴다.
 */
@Service
class SearchResultArticleFetcher(
    @Qualifier("searchExternalWebClient") private val webClient: WebClient,
    private val integrationV2Properties: IntegrationV2Properties
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 상위 [maxArticles]개 URL만 시도. 성공한 항목만 `url -> 본문 발췌` 맵으로 반환.
     */
    fun fetchBodiesForItems(items: List<SearchResultItem>): Mono<Map<String, String>> {
        val cfg = integrationV2Properties.datedSearch
        if (!cfg.fetchArticleBodies || items.isEmpty()) {
            return Mono.just(emptyMap())
        }
        val slice = items.take(cfg.maxArticles.coerceAtLeast(1))
        val timeout = Duration.ofSeconds(cfg.fetchTimeoutSeconds.coerceAtLeast(3).toLong())
        return Flux.fromIterable(slice)
            .filter { item -> isAllowedHttpUrl(item.url) }
            .flatMap(
                { item ->
                    fetchHtml(item.url, timeout)
                        .map { text -> item.url to text }
                },
                cfg.maxConcurrency.coerceIn(1, 16)
            )
            .filter { (_, text) -> text.isNotBlank() }
            .collectList()
            .map { pairs -> pairs.toMap() }
            .doOnNext { m ->
                log.info(
                    "Article fetch: requestedUpTo={} succeededWithBody={}",
                    slice.size,
                    m.size
                )
            }
    }

    private fun fetchHtml(url: String, timeout: Duration): Mono<String> {
        val uri = try {
            URI.create(url.trim())
        } catch (_: Exception) {
            return Mono.just("")
        }
        val cfg = integrationV2Properties.datedSearch
        return webClient.get()
            .uri(uri)
            .header(HttpHeaders.ACCEPT, "text/html,application/xhtml+xml,*/*;q=0.8")
            .header(
                HttpHeaders.USER_AGENT,
                "Mozilla/5.0 (compatible; CantamonySearchBot/1.0; +https://cantamony.com)"
            )
            .retrieve()
            .bodyToMono(String::class.java)
            .timeout(timeout)
            .map { html -> HtmlArticleTextExtractor.extract(html, cfg.maxCharsPerArticle) }
            .onErrorResume { e ->
                log.debug("Article fetch failed url={} msg={}", url, e.message)
                Mono.just("")
            }
    }

    companion object {

        fun isAllowedHttpUrl(url: String): Boolean {
            return try {
                val uri = URI.create(url.trim())
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme != "http" && scheme != "https") return false
                val host = uri.host ?: return false
                if (host.equals("localhost", ignoreCase = true)) return false
                if (host == "127.0.0.1" || host == "::1" || host == "0.0.0.0") return false
                if (host.endsWith(".localhost", ignoreCase = true)) return false
                if (host == "169.254.169.254") return false
                if (host.startsWith("10.")) return false
                if (host.startsWith("192.168.")) return false
                if (host.startsWith("169.254.")) return false
                val m = Regex("^172\\.(\\d+)\\.").find(host)
                if (m != null) {
                    val second = m.groupValues[1].toIntOrNull() ?: return true
                    if (second in 16..31) return false
                }
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
