package com.cantamony.aicoreintelligenceapi.service.search

/**
 * 멀티 소스 RAG용 컨텍스트 문자열.
 * Raw API 응답은 [SearchResultItem](title, snippet, url)으로 정제된 뒤 여기서 합쳐진다.
 */
object SearchRagContextFormatter {

    private val sourceOrder = listOf(
        SearchSource.GOOGLE,
        SearchSource.NAVER,
        SearchSource.KAKAO,
        SearchSource.OLLAMA_CLOUD_WEB,
        SearchSource.OLLAMA_WEB
    )

    fun build(items: List<SearchResultItem>): String {
        if (items.isEmpty()) {
            return "---\n(검색 결과 없음)\n---"
        }
        val bySource = items.groupBy { it.source }
        return buildString {
            appendLine("---")
            for (src in sourceOrder) {
                val list = bySource[src].orEmpty()
                if (list.isEmpty()) continue
                appendLine("[Source: ${ragSectionTitle(src)}]")
                for (item in list) {
                    val title = singleLine(item.title)
                    val content = singleLine(item.snippet)
                    val url = singleLine(item.url)
                    appendLine("- Title: $title / Content: $content / URL: $url")
                }
            }
            append("---")
        }
    }

    /**
     * 본문 추출에 성공한 URL은 발췌 텍스트를, 실패한 항목은 스니펫으로 [종합 분석] 프롬프트용 컨텍스트를 만든다.
     */
    fun buildForAnalysisWithOptionalBodies(
        items: List<SearchResultItem>,
        articleTextByUrl: Map<String, String>
    ): String {
        if (items.isEmpty()) {
            return "---\n(검색 결과 없음)\n---"
        }
        return buildString {
            appendLine("---")
            for (item in items) {
                val url = singleLine(item.url)
                val title = singleLine(item.title)
                val body = articleTextByUrl[url]?.trim().orEmpty()
                if (body.isNotEmpty()) {
                    appendLine("[본문 발췌] URL: $url")
                    appendLine("Title: $title")
                    appendLine(body)
                    appendLine()
                } else {
                    val snippet = singleLine(item.snippet)
                    appendLine("[스니펫만] URL: $url / Title: $title / Snippet: $snippet")
                }
            }
            append("---")
        }
    }

    fun ragSectionTitle(source: SearchSource): String = when (source) {
        SearchSource.GOOGLE -> "Google"
        SearchSource.NAVER -> "Naver"
        SearchSource.KAKAO -> "Kakao"
        SearchSource.OLLAMA_CLOUD_WEB -> "OllamaWeb"
        SearchSource.OLLAMA_WEB -> "Wiki"
    }

    private fun singleLine(s: String): String =
        s.trim().replace("\r\n", " ").replace("\n", " ").replace("\r", " ").replace(Regex("\\s+"), " ")
}
