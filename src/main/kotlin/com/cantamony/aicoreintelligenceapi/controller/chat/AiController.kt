package com.cantamony.aicoreintelligenceapi.controller.chat

import com.cantamony.aicoreintelligenceapi.service.chat.text.AiChatService
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import org.springframework.http.HttpStatus
import reactor.core.publisher.Flux

@RestController
@RequestMapping("/chat")
class AiController(private val aiChatService: AiChatService) {

    private val log = LoggerFactory.getLogger(javaClass)
    data class LessChatRequest(
        val message: String,
        val temperature: Double? = null
    )

    /** 사용자 구분용 고유 ID + 클라이언트가 관리하는 대화 ID. Redis 키: ai:memory:{userId}:{conversationId} */
    data class StateChatRequest(
        val userId: String,
        val conversationId: String,
        val message: String,
        val temperature: Double? = null,
        /** 이 메시지에 첨부된 이미지 S3 키 목록. 채팅 불러오기 시 대화 순서에 맞춰 표시됨 */
        val imageKeys: List<String>? = null
    )

    // SSE: 대화 기억 없이 단발 응답
    @PostMapping(value = ["/state-less"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessageStream(
        @RequestBody request: LessChatRequest
    ): Flux<String> {
        log.debug("POST /chat/state-less message={}", request.message.take(100))
        return aiChatService.chatStateless(
            conversationId = "",
            userMessage = request.message,
            temperature = request.temperature
        )
    }

    // SSE: conversationId별 대화를 Redis에 저장·조회. userId/conversationId 필수 (default 키 저장 방지)
    @PostMapping(value = ["/state"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendStatefulMessageStream(
        @RequestBody request: StateChatRequest
    ): Flux<String> {
        log.debug("POST /chat/state userId={} conversationId={} message={}", request.userId, request.conversationId, request.message.take(100))
        if (request.userId.isBlank() || request.conversationId.isBlank()) {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "userId와 conversationId는 필수입니다. (default 키 저장 방지)"
            )
        }
        return aiChatService.chatStream(
            userId = request.userId,
            conversationId = request.conversationId,
            userMessage = request.message,
            temperature = request.temperature,
            imageKeys = request.imageKeys
        )
    }
}