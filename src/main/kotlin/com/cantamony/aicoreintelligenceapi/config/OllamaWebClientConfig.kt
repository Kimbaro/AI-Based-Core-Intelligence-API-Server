package com.cantamony.aicoreintelligenceapi.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.codec.ClientCodecConfigurer
import org.springframework.web.reactive.function.client.ExchangeStrategies
import org.springframework.web.reactive.function.client.WebClient

/**
 * Ollama REST API 호출용 WebClient.
 * 이미지 생성 등 Chat API 외 엔드포인트(/api/generate 등) 호출에 사용.
 * 이미지 생성 응답(base64 PNG)이 256KB를 넘으므로 maxInMemorySize를 10MB로 설정.
 */
@Configuration
class OllamaWebClientConfig {

    @Value("\${spring.ai.ollama.base-url:http://localhost:11434}")
    private lateinit var ollamaBaseUrl: String

    @Bean
    fun ollamaWebClient(): WebClient {
        val size = 10 * 1024 * 1024 // 10MB (이미지 생성 JSON 응답용)
        val strategies = ExchangeStrategies.builder()
            .codecs { configurer: ClientCodecConfigurer ->
                configurer.defaultCodecs().maxInMemorySize(size)
            }
            .build()
        return WebClient.builder()
            .baseUrl(ollamaBaseUrl)
            .exchangeStrategies(strategies)
            .build()
    }
}
