package com.cantamony.aicoreintelligenceapi.config

import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

/**
 * 연동 API v2 응답에 Cache-Control: no-store 부여 (GET이나 부작용·비용 있는 호출 캐시 방지).
 */
@Component
@Order(-100)
class IntegrationV2CacheControlWebFilter : WebFilter {

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()
        if (path.startsWith("/api/v2")) {
            exchange.response.headers.set("Cache-Control", "no-store")
        }
        return chain.filter(exchange)
    }
}
