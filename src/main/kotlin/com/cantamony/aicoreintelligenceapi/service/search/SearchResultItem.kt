package com.cantamony.aicoreintelligenceapi.service.search

/**
 * 검색 API별 Raw 응답에서 정제한 단일 문서 단위 (제목, 요약 스니펫, 출처 URL, 엔진 구분).
 */
data class SearchResultItem(
    val title: String,
    val snippet: String,
    val url: String,
    val source: SearchSource
)
