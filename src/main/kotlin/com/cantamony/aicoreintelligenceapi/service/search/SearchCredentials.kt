package com.cantamony.aicoreintelligenceapi.service.search

/**
 * 요청당 검색 API 자격증명(서버에 저장하지 않음).
 * **주 경로:** [com.cantamony.aicoreintelligenceapi.controller.chat.AiController]의 `searchKeys` JSON.
 * 필드가 비어 있으면 [com.cantamony.aicoreintelligenceapi.config.SearchProperties]로 폴백한다.
 */
data class SearchCredentials(
    val googleApiKey: String? = null,
    val googleCx: String? = null,
    val naverClientId: String? = null,
    val naverClientSecret: String? = null,
    /** blog | news | webkr — null이면 서버 기본값 */
    val naverKind: String? = null,
    /** 카카오 Daum 웹문서 검색 REST API 키 — null이면 [SearchProperties.kakao] 폴백 */
    val kakaoRestApiKey: String? = null,
    /** Ollama Cloud web_search Bearer 키 — null이면 [SearchProperties.ollamaCloudWeb] 폴백 */
    val ollamaApiKey: String? = null
) {
    companion object {
        val EMPTY = SearchCredentials()
    }
}
