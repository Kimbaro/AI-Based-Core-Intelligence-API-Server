package com.cantamony.aicoreintelligenceapi.config

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "app.search")
data class SearchProperties(
    var google: Google = Google(),
    var naver: Naver = Naver(),
    var kakao: Kakao = Kakao(),
    var ollamaCloudWeb: OllamaCloudWeb = OllamaCloudWeb(),
    var ollamaWeb: OllamaWeb = OllamaWeb()
) {
    data class Google(
        /** Custom Search JSON API key */
        var apiKey: String = "",
        /** Search engine ID (cx) */
        var cx: String = ""
    )

    data class Naver(
        var clientId: String = "",
        var clientSecret: String = "",
        /** blog | news | webkr */
        var kind: String = "webkr"
    )

    /**
     * 카카오(다음) 웹문서 검색.
     * 우선순위: 요청 본문 `searchKeys.kakaoRestApiKey`(설계상 기본) → `app.search.kakao.rest-api-key` / `KAKAO_REST_API_KEY`(운영 폴백).
     */
    data class Kakao(
        var restApiKey: String = "",
        var enabled: Boolean = true
    )

    /**
     * Ollama Cloud Web Search API (ollama.com). 키: 요청 searchKeys.ollamaApiKey → api-key / OLLAMA_API_KEY.
     */
    data class OllamaCloudWeb(
        var enabled: Boolean = true,
        var apiKey: String = "",
        /** 1~10, API 기본 5 */
        var maxResults: Int = 5,
        var baseUrl: String = "https://ollama.com"
    )

    data class OllamaWeb(
        /** 비활성 시 해당 프로바이더는 빈 결과 */
        var enabled: Boolean = true,
        /**
         * true: 한국어 위키백과 API로 보조 출처 수집 (API 키 불필요).
         * false: 비활성과 동일하게 빈 결과.
         */
        var useWikipediaAssist: Boolean = true,
        /**
         * 위키백과 사이트 원점 (스킴+호스트).
         * 검색: `{base}/w/rest.php/v1/search/page` (MediaWiki Core REST).
         * 페이지 요약 등: `{base}/api/rest_v1/page/summary/{title}` — [REST 연습장](https://ko.wikipedia.org/api/rest_v1/)과 동일 호스트.
         */
        var wikipediaSiteBase: String = "https://ko.wikipedia.org"
    )
}
