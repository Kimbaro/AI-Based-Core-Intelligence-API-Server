package com.cantamony.aicoreintelligenceapi.config

import org.slf4j.LoggerFactory
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

/**
 * 연동 API v2(`/api/v2/…` 전체) 호출·완료 시 INFO 로그 (경로, 쿼리 길이, 클라이언트, HTTP 상태).
 * 쿼리 문자열 전체는 로그에 넣지 않습니다(민감 정보·길이 제한).
 */
@Component
@Order(-99)
class IntegrationV2RequestLoggingWebFilter : WebFilter {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()
        if (!path.startsWith("/api/v2")) {
            return chain.filter(exchange)
        }
        val method = exchange.request.method.name()
        val queryLen = exchange.request.uri.query?.length ?: 0
        val remote = exchange.request.headers.getFirst("X-Forwarded-For")
            ?.split(",")
            ?.firstOrNull()
            ?.trim()
            ?: exchange.request.remoteAddress?.address?.hostAddress
            ?: "-"
        log.info("Integration v2 -> {} {} queryChars={} remote={}", method, path, queryLen, remote)
        return chain.filter(exchange).doFinally {
            val code = exchange.response.statusCode
            val status = code?.value() ?: HttpStatus.OK.value()
            log.info("Integration v2 <- {} {} status={}", method, path, status)
        }
    }
}
