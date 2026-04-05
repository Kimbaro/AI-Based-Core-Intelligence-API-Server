package com.cantamony.aicoreintelligenceapi.service.search

/**
 * 멀티 소스 RAG 출처 (Google / Naver / Kakao / Ollama Cloud 웹검색 / Wikipedia 보조).
 * OLLAMA_WEB은 한국어 위키백과 MediaWiki API 검색에 매핑되며, RAG 컨텍스트 문자열에서는 "Wiki" 섹션으로 표시된다.
 * OLLAMA_CLOUD_WEB은 [ollama.com/api/web_search](https://docs.ollama.com/capabilities/web-search) 결과다.
 */
enum class SearchSource {
    GOOGLE,
    NAVER,
    KAKAO,
    OLLAMA_CLOUD_WEB,
    OLLAMA_WEB
}
