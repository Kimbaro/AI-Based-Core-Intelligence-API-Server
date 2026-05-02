package com.cantamony.aicoreintelligenceapi.service.search

import com.cantamony.aicoreintelligenceapi.config.SearchProperties
import com.cantamony.aicoreintelligenceapi.service.search.truncateForLog
import com.cantamony.aicoreintelligenceapi.service.search.searchCredentialSummary
import com.cantamony.aicoreintelligenceapi.service.search.provider.GoogleCustomSearchProvider
import com.cantamony.aicoreintelligenceapi.service.search.provider.KakaoWebSearchProvider
import com.cantamony.aicoreintelligenceapi.service.search.provider.NaverSearchProvider
import com.cantamony.aicoreintelligenceapi.service.search.provider.OllamaCloudWebSearchProvider
import com.cantamony.aicoreintelligenceapi.service.search.provider.OllamaWebSearchProvider
import kotlinx.coroutines.reactor.awaitSingle
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

@Service
class SearchService(
    private val searchProperties: SearchProperties,
    private val googleCustomSearchProvider: GoogleCustomSearchProvider,
    private val naverSearchProvider: NaverSearchProvider,
    private val kakaoWebSearchProvider: KakaoWebSearchProvider,
    private val ollamaCloudWebSearchProvider: OllamaCloudWebSearchProvider,
    private val ollamaWebSearchProvider: OllamaWebSearchProvider
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * Google / Naver / Kakao / Ollama Cloud 웹검색 / Wikipedia(위키 보조)를 **Reactor 병합(Flux.merge)**으로 동시에 호출한 뒤 합친다.
     * (코루틴에서 소스마다 [Mono.awaitSingle]을 중첩 호출하면 `subscribeOn` 체인과 충돌해 일부 소스만 빈 결과가 되는 경우가 있어,
     * 병렬은 Reactor 한 번의 구독으로 처리한다.)
     *
     * 한 소스가 실패해도 [onErrorReturn]으로 빈 리스트만 내고 나머지는 유지한다.
     */
    fun searchAll(query: String, credentials: SearchCredentials = SearchCredentials.EMPTY): Mono<List<SearchResultItem>> {
        val q = query.trim()
        log.info(
            "Search API [merge] parallel(reactor merge) start queryLength={} query=\"{}\" credentials={}",
            q.length,
            truncateForLog(q),
            searchCredentialSummary(credentials, searchProperties)
        )
        return Flux.merge(
            googleCustomSearchProvider.search(query, credentials).onErrorReturn(emptyList()),
            naverSearchProvider.search(query, credentials).onErrorReturn(emptyList()),
            kakaoWebSearchProvider.search(query, credentials).onErrorReturn(emptyList()),
            ollamaCloudWebSearchProvider.search(query, credentials).onErrorReturn(emptyList()),
            ollamaWebSearchProvider.search(query, credentials).onErrorReturn(emptyList())
        )
            .collectList()
            .map { lists ->
                val merged = mergeDistinct(lists.flatten())
                limitPerSource(merged, perSource = SEARCH_ALL_PER_ENGINE)
            }
            .doOnNext { merged ->
                val bySource = merged.groupingBy { it.source }.eachCount()
                log.info(
                    "Search API [merge] merged totalCount={} bySource={}",
                    merged.size,
                    bySource
                )
                if (merged.isNotEmpty() &&
                    bySource[SearchSource.GOOGLE] == null &&
                    bySource[SearchSource.NAVER] == null &&
                    bySource[SearchSource.KAKAO] == null &&
                    bySource[SearchSource.OLLAMA_CLOUD_WEB] == null
                ) {
                    log.warn(
                        "Search API [merge] only Wiki(OLLAMA_WEB) had hits; Google/Naver/Kakao/OllamaCloudWeb empty. " +
                            "Set search keys (or app.search.*). credentials={}",
                        searchCredentialSummary(credentials, searchProperties)
                    )
                }
            }
    }

    /**
     * 연동 API `/api/v2` 전용: **네이버·카카오(다음) 웹문서 검색만** 병렬 호출한다. Google / Ollama Cloud / 위키 보조는 호출하지 않는다.
     * 각 엔진 **지정 건수**(기본 2건)만 API에서 받아온 뒤 URL 기준 중복 제거한다.
     */
    fun searchNaverAndKakaoOnly(
        query: String,
        credentials: SearchCredentials = SearchCredentials.EMPTY,
        perEngine: Int = V2_DEFAULT_PER_ENGINE
    ): Mono<List<SearchResultItem>> {
        val q = query.trim()
        val n = perEngine.coerceIn(1, 30)
        log.info(
            "Search API [merge v2 naver+kakao only] start perEngine={} queryLength={} query=\"{}\" credentials={}",
            n,
            q.length,
            truncateForLog(q),
            searchCredentialSummary(credentials, searchProperties)
        )
        return Flux.merge(
            naverSearchProvider.searchWithDisplay(query, credentials, n).onErrorReturn(emptyList()),
            kakaoWebSearchProvider.searchWithSize(query, credentials, n).onErrorReturn(emptyList())
        )
            .collectList()
            .map { lists -> mergeDistinct(lists.flatten(), maxTotal = n * 2) }
            .doOnNext { merged ->
                val bySource = merged.groupingBy { it.source }.eachCount()
                log.info(
                    "Search API [merge v2 naver+kakao only] merged totalCount={} bySource={}",
                    merged.size,
                    bySource
                )
                if (merged.isEmpty()) {
                    log.warn(
                        "Search API [merge v2 naver+kakao only] no hits; check Naver/Kakao keys (app.integration.v2.search-keys or app.search). credentials={}",
                        searchCredentialSummary(credentials, searchProperties)
                    )
                }
            }
    }

    /**
     * 코루틴 호출부용: [searchAll] 결과를 한 번만 suspend로 기다린다.
     */
    suspend fun searchAllParallel(
        query: String,
        credentials: SearchCredentials = SearchCredentials.EMPTY
    ): List<SearchResultItem> =
        searchAll(query, credentials).awaitSingle()

    private fun mergeDistinct(items: List<SearchResultItem>, maxTotal: Int = 15): List<SearchResultItem> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<SearchResultItem>()
        for (item in items) {
            val key = item.url.lowercase().trim()
            if (key.isNotBlank() && seen.add(key)) {
                out.add(item)
            }
        }
        return out.take(maxTotal.coerceAtLeast(1))
    }

    /**
     * 엔진(소스)별로 최대 [perSource]개만 활용한다.
     * 호출 순서를 유지하며(우선 도착/병합 순서), 엔진별 quota를 넘는 항목은 버린다.
     */
    private fun limitPerSource(items: List<SearchResultItem>, perSource: Int): List<SearchResultItem> {
        val n = perSource.coerceAtLeast(1)
        val counts = HashMap<SearchSource, Int>()
        val out = ArrayList<SearchResultItem>(items.size)
        for (item in items) {
            val c = counts[item.source] ?: 0
            if (c >= n) continue
            counts[item.source] = c + 1
            out.add(item)
        }
        return out
    }

    companion object {
        /** `/api/v2/search/dated` 등: 네이버·카카오 각 API에서 가져올 건수 */
        const val V2_DEFAULT_PER_ENGINE: Int = 2
        /** `/chat` RAG 검색: 엔진별 최대 활용 건수 */
        const val SEARCH_ALL_PER_ENGINE: Int = 2
    }
}
