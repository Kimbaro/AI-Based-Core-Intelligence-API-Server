package com.cantamony.aicoreintelligenceapi.config

import com.cantamony.aicoreintelligenceapi.service.search.SearchCredentials
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.NestedConfigurationProperty

@ConfigurationProperties("app.integration.v2")
data class IntegrationV2Properties(
    /** GET 쿼리 `message` / `prompt` 최대 문자 수 */
    val maxQueryChars: Int = 4096,
    /**
     * true면 모든 `/api/v2/…` 요청에 `token` 쿼리가 필요하고 DB `member.token`과 일치해야 한다.
     * 로컬 개발 등에서는 false로 끌 수 있다.
     */
    val requireMemberToken: Boolean = true,
    /** 날짜 해석·표시에 사용하는 타임존 */
    val zoneId: String = "Asia/Seoul",
    /** `GET /api/v2/search/dated` — 상위 검색 링크 HTML 본문 추출 옵션 */
    val datedSearch: DatedSearchFetchProperties = DatedSearchFetchProperties(),
    /**
     * `/api/v2` 전용 검색 API 키. 비어 있으면 [com.cantamony.aicoreintelligenceapi.config.SearchProperties](`app.search`)와 동일한 폴백 규칙.
     * `/api/v1` POST의 `searchKeys`와는 별개이며 v1은 요청 본문 키를 유지한다.
     */
    @NestedConfigurationProperty
    val searchKeys: IntegrationV2SearchKeys = IntegrationV2SearchKeys()
) {
    /** [SearchService] 등에 넘길 [SearchCredentials]. */
    fun searchCredentialsForV2(): SearchCredentials {
        val s = searchKeys
        return SearchCredentials(
            naverClientId = s.naverClientId.takeIf { it.isNotBlank() },
            naverClientSecret = s.naverClientSecret.takeIf { it.isNotBlank() },
            kakaoRestApiKey = s.kakaoRestApiKey.takeIf { it.isNotBlank() },
            ollamaApiKey = s.ollamaApiKey.takeIf { it.isNotBlank() }
        )
    }
}

data class IntegrationV2SearchKeys(
    val naverClientId: String = "",
    val naverClientSecret: String = "",
    val kakaoRestApiKey: String = "",
    val ollamaApiKey: String = ""
)

data class DatedSearchFetchProperties(
    /** 네이버·카카오 검색 API 각각에서 가져올 건수(기본 2 → 최대 4URL) */
    val perEngineResults: Int = 2,
    /** true면 상위 N개 URL을 GET하여 본문 추출 후 종합 분석에 사용 */
    val fetchArticleBodies: Boolean = true,
    /** 본문을 가져올 검색 결과 상한(순서 유지). `perEngineResults*2`에 맞추는 것을 권장 */
    val maxArticles: Int = 4,
    /** 기사당 본문 최대 문자 수(토큰·지연 제어) */
    val maxCharsPerArticle: Int = 5000,
    /** URL당 HTTP 타임아웃(초) */
    val fetchTimeoutSeconds: Int = 12,
    /** 동시에 여는 연결 수 */
    val maxConcurrency: Int = 3
)
