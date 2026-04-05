package com.cantamony.aicoreintelligenceapi.service.search

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.ObjectMapper

@JsonInclude(JsonInclude.Include.NON_NULL)
data class SnowiiStreamEvent(
    val type: String,
    val phase: String? = null,
    val delta: String? = null,
    val searchBased: Boolean? = null,
    val sources: List<SourceRef>? = null
) {
    data class SourceRef(val title: String, val url: String, val source: String)
}

object SnowiiSseFormatter {

    /**
     * WebFlux `text/event-stream` 응답에서 각 항목이 `data: <이 문자열>\n\n` 형태로 전송되므로
     * 여기서는 JSON 본문만 반환한다.
     */
    fun line(mapper: ObjectMapper, event: SnowiiStreamEvent): String =
        mapper.writeValueAsString(event)
}
