package com.cantamony.aicoreintelligenceapi.service.search

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * HTML 응답에서 뉴스/기사 본문에 가까운 텍스트를 뽑는다. 사이트마다 구조가 달라 완벽하지 않을 수 있다.
 */
object HtmlArticleTextExtractor {

    private val noiseSelectors =
        "script, style, nav, footer, noscript, iframe, svg, header, aside, form"

    /** 국내외 뉴스·블로그에서 자주 쓰는 본문 컨테이너 후보 */
    private val contentSelectors = listOf(
        "article",
        "main",
        "[role=main]",
        "#articleBodyContents",
        "#newsEndContents",
        "#harmonyContainer",
        ".article_body",
        ".article-body",
        ".news_end_body",
        ".go_trans._article_content",
        "#articleBody",
        ".article_view"
    )

    fun extract(html: String, maxChars: Int): String {
        if (html.isBlank()) return ""
        val doc: Document = Jsoup.parse(html)
        doc.select(noiseSelectors).remove()
        var el = contentSelectors.firstNotNullOfOrNull { sel -> doc.selectFirst(sel) }
        if (el == null) {
            el = doc.body()
        }
        val text = el.text().trim()
        val collapsed = text.replace(Regex("\\s+"), " ")
        val cap = maxChars.coerceIn(500, 50_000)
        return collapsed.take(cap)
    }
}
