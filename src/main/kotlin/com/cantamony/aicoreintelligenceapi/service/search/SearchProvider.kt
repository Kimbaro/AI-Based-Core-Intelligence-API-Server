package com.cantamony.aicoreintelligenceapi.service.search

import reactor.core.publisher.Mono

/**
 * 단일 검색 소스(Google / Naver / Ollama 웹 보조) 계약.
 */
fun interface SearchProvider {

    fun search(query: String, credentials: SearchCredentials): Mono<List<SearchResultItem>>
}
