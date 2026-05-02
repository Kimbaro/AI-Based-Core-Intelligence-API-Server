package com.cantamony.aicoreintelligenceapi.config

import com.cantamony.aicoreintelligenceapi.database.repository.psql.MemberRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

/**
 * `/api/v2/…` 요청에 `token` 쿼리 파라미터를 요구하고, PostgreSQL `member.token`과 일치하는지 검사한다.
 * CORS preflight(`OPTIONS`)는 통과시킨다.
 */
@Component
@Order(-101)
class IntegrationV2MemberTokenWebFilter(
    private val memberRepository: MemberRepository,
    private val integrationV2Properties: IntegrationV2Properties,
    private val objectMapper: ObjectMapper
) : WebFilter {

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = exchange.request.path.value()
        if (!path.startsWith("/api/v2")) {
            return chain.filter(exchange)
        }
        if (exchange.request.method == HttpMethod.OPTIONS) {
            return chain.filter(exchange)
        }
        if (!integrationV2Properties.requireMemberToken) {
            return chain.filter(exchange)
        }
        val token = exchange.request.queryParams.getFirst("token")?.trim()
        if (token.isNullOrBlank()) {
            return writeJson(exchange, HttpStatus.UNAUTHORIZED, "TOKEN_REQUIRED", "token 쿼리 파라미터가 필요합니다.")
        }
        return memberRepository.findByToken(token)
            .flatMap { chain.filter(exchange) }
            .switchIfEmpty(
                writeJson(
                    exchange,
                    HttpStatus.UNAUTHORIZED,
                    "TOKEN_INVALID",
                    "유효하지 않은 token입니다. member.token과 일치하는 회원이 없습니다."
                )
            )
    }

    private fun writeJson(
        exchange: ServerWebExchange,
        status: HttpStatus,
        code: String,
        message: String
    ): Mono<Void> {
        exchange.response.statusCode = status
        exchange.response.headers.contentType = MediaType.APPLICATION_JSON
        val body = objectMapper.writeValueAsBytes(
            mapOf(
                "success" to false,
                "code" to code,
                "message" to message
            )
        )
        val buf = exchange.response.bufferFactory().wrap(body)
        return exchange.response.writeWith(Mono.just(buf))
    }
}
