package com.cantamony.aicoreintelligenceapi.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.reactive.CorsWebFilter
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource

/**
 * CORS 설정 (WebFlux).
 * - 허용 Origin: https://snowii.cantamony.com, http://localhost:5173 (로컬 개발)
 * - Preflight(OPTIONS) 응답에 Access-Control-Allow-* 헤더 포함.
 */
@Configuration
class CorsConfig {

    @Bean
    fun corsWebFilter(): CorsWebFilter {
        val config = CorsConfiguration().apply {
            allowCredentials = true
            maxAge = 3600L

            addAllowedOriginPattern("https://snowii.cantamony.com")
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
            registerCorsConfiguration("/**", config)
        }
        return CorsWebFilter(source)
    }
}
