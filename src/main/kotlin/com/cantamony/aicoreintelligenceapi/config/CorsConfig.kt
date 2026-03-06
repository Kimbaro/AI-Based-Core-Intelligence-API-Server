package com.cantamony.aicoreintelligenceapi.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.reactive.CorsWebFilter
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource

/**
 * CORS 설정: 프론트엔드(예: http://localhost:5173)에서 오는 cross-origin 요청 허용.
 */
@Configuration
class CorsConfig {

    @Bean
    fun corsWebFilter(): CorsWebFilter {
        val config = CorsConfiguration().apply {
            allowCredentials = true
            // 개발용: 로컬 및 동일 네트워크 대역(192.168.x.x)에서 접속하는 Vite dev 서버 허용
            addAllowedOriginPattern("http://localhost:5173")
            addAllowedOriginPattern("http://127.0.0.1:5173")
            addAllowedOriginPattern("http://192.168.*:5173")
            addAllowedHeader("*")
            addAllowedMethod("GET")
            addAllowedMethod("POST")
            addAllowedMethod("OPTIONS")
        }
        val source = UrlBasedCorsConfigurationSource().apply {
            registerCorsConfiguration("/**", config)
        }
        return CorsWebFilter(source)
    }
}
