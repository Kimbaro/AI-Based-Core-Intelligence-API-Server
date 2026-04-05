package com.cantamony.aicoreintelligenceapi.config

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * 이전에는 [ObjectMapper]를 인자 없이 생성해 Kotlin 데이터 클래스·중첩 필드([searchKeys])가
 * JSON에서 채워지지 않았다. [kotlinModule] 등록으로 요청 본문 역직렬화가 동작한다.
 */
@Configuration
class JacksonObjectMapperConfig {

    @Bean
    fun objectMapper(): ObjectMapper =
        ObjectMapper().registerModule(kotlinModule())
}
