package com.cantamony.aicoreintelligenceapi.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.reactive.CorsWebFilter
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource

/**
 * CORS 설정 (WebFlux).
 *
 * - api v2 하위 경로: 모든 Origin 허용 (연동·임의 환경). 와일드카드 Origin과 함께 쓰기 위해 allowCredentials 는 false.
 * - 그 외 전체 경로: cantamony·로컬 Vite 등 지정 Origin + allowCredentials true.
 *
 * 등록 순서: v2 패턴을 먼저 등록해 매칭 시 우선 적용.
 */
@Configuration
class CorsConfig {

    @Bean
    fun corsWebFilter(): CorsWebFilter {
        val apiV2Permissive = CorsConfiguration().apply {
            allowCredentials = false
            maxAge = 3600L
            addAllowedOriginPattern("*")
            addAllowedHeader("*")
            addAllowedMethod("GET")
            addAllowedMethod("POST")
            addAllowedMethod("PUT")
            addAllowedMethod("DELETE")
            addAllowedMethod("OPTIONS")
            addAllowedMethod("PATCH")
        }

        val defaultRestricted = CorsConfiguration().apply {
            allowCredentials = true
            maxAge = 3600L

            addAllowedOriginPattern("https://snowii.cantamony.com")
            addAllowedOriginPattern("https://api.cantamony.com")
            addAllowedOriginPattern("http://localhost:5173")
            addAllowedOriginPattern("http://127.0.0.1:5173")
            addAllowedOriginPattern("http://192.168.*:5173")

            addAllowedHeader("*")
            addAllowedMethod("GET")
            addAllowedMethod("POST")
            addAllowedMethod("PUT")
            addAllowedMethod("DELETE")
            addAllowedMethod("OPTIONS")
            addAllowedMethod("PATCH")
        }

        val source = UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/api/v2/**", apiV2Permissive)
            registerCorsConfiguration("/**", defaultRestricted)
        }
        return CorsWebFilter(source)
    }
}
