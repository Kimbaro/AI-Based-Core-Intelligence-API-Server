package com.cantamony.aicoreintelligenceapi.service.chat.support

import org.springframework.ai.ollama.api.OllamaChatOptions
import org.springframework.stereotype.Component

/**
 * 회원/비회원/비전용 Ollama 옵션을 일관되게 생성하는 팩토리.
 * 프로퍼티에 의존하지 않고 팩토리 내부 상수로 모델을 관리한다.
 *
 * - 비회원: gemma2:2b, 자연스러운 대화 (축약 없음)
 * - 회원 상호채팅: gpt-oss:20b
 * - 이미지 분석: llava (채팅 내용 기반 분석, 없으면 "이미지 분석"만 수행)
 * - 이미지 생성: x/flux2-klein:4b (한글 채팅 입력 → 영어 프롬프트 변환 후 생성)
 */
@Component
class OllamaOptionsFactory {

    /**
     * 비회원(단발 체험용) 옵션
     */
    fun guestOptions(temperature: Double? = null): OllamaChatOptions =
        OllamaChatOptions.builder()
            .model(MODEL_GUEST)
            .temperature(temperature ?: 0.3)
            .build()

    /**
     * 회원(대화형) 옵션 — 상호채팅용
     */
    fun freeMemberOptions(temperature: Double? = null): OllamaChatOptions =
        OllamaChatOptions.builder()
            .model(MODEL_MEMBER)
            .temperature(temperature ?: 0.8)
            .build()

    /**
     * 회원 상호채팅용 옵션 (gpt-oss)
     */
    fun premiumMemberOptions(temperature: Double? = null): OllamaChatOptions =
        OllamaChatOptions.builder()
            .model(MODEL_PREMIUM)
            .temperature(temperature ?: 0.8)
            .build()

    /**
     * 이미지 분석(비전) 전용 옵션
     */
    fun visionOptions(temperature: Double? = null): OllamaChatOptions =
        OllamaChatOptions.builder()
            .model(MODEL_VISION)
            .temperature(temperature ?: 0.7)
            .build()

    /** [SEARCH]/[DIRECT] 라우팅 전용 — gemma2:2b, 저온·짧은 판별 */
    fun intentRouterOptions(temperature: Double? = null): OllamaChatOptions =
        OllamaChatOptions.builder()
            .model(MODEL_GUEST)
            .temperature(temperature ?: 0.1)
            .build()

    /** 검색 결과 압축 요약 전용 — gemma2:2b */
    fun searchSummarizeOptions(temperature: Double? = null): OllamaChatOptions =
        OllamaChatOptions.builder()
            .model(MODEL_GUEST)
            .temperature(temperature ?: 0.35)
            .build()

    companion object {
//        private const val MODEL_GUEST = "gemma2:2b"
//        private const val MODEL_MEMBER = "gemma2:2b"
//        private const val MODEL_PREMIUM = "gemma2:2b"

        private const val MODEL_GUEST = "gemma2:2b"
        private const val MODEL_MEMBER = "gemma2:9b"
        private const val MODEL_PREMIUM = "gemma2:9b"

        /** 이미지 분석용 (llava) */
        private const val MODEL_VISION = "llava"
        /** 이미지 생성용 (flux2-klein 4b) */
        const val MODEL_IMAGE_GEN = "x/flux2-klein:4b"
        /** 저사양 최적화 기본 너비 (생성 속도 향상, 340px) */
        const val DEFAULT_IMAGE_WIDTH = 340
    }
}

