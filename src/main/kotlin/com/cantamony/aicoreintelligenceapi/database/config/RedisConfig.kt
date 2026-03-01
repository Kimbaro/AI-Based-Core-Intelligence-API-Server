package com.cantamony.aicoreintelligenceapi.database.config

import org.springframework.context.annotation.Configuration

/**
 * Redis 관련 설정.
 * ReactiveRedisTemplate 빈은 Spring Boot 자동 설정으로 주입됨.
 * 확장 시 직렬화(JSON) 전용 Template 빈 추가는 여기서 수행.
 */
@Configuration
class RedisConfig
