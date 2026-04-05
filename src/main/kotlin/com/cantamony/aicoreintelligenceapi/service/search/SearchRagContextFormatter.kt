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
