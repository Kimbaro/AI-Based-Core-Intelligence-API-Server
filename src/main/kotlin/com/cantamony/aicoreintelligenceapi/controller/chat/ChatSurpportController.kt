package com.cantamony.aicoreintelligenceapi.controller.chat

import com.cantamony.aicoreintelligenceapi.database.entity.psql.Conversation
import com.cantamony.aicoreintelligenceapi.service.chat.support.ConversationService
import org.slf4j.LoggerFactory
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

@RestController
@RequestMapping("/api/v1/chat/support")
class ChatSurpportController(private val conversationService: ConversationService) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class StartConversationRequest(
        val userId: String,
        val conversationId: String,
        val firstMessage: String
    )

    data class MessageLoadRequest(
        val userId: String,
        val conversationId: String
    )

    /** 대화 시작: LLM 요약으로 대화주제 생성 후 conversation INSERT */
    @PostMapping("/conversations/start")
    fun startConversation(@RequestBody request: StartConversationRequest): Mono<Conversation> {
        log.debug("POST /chat/support/conversations/start userId={} conversationId={}", request.userId, request.conversationId)
        return conversationService.startConversation(
            userId = request.userId,
            conversationId = request.conversationId,
            firstMessage = request.firstMessage
        )
    }

    /** chatLoad: 해당 사용자 대화 토픽만 조회 (userId, conversationId, topic) */
    @GetMapping("/load")
    fun chatLoad(@RequestParam userId: String): Flux<Conversation> {
        log.debug("GET /chat/support/load userId={}", userId)
        return conversationService.chatLoad(userId)
    }

    /** chatMessageLoad: 해당 대화 메시지 PSQL 조회 후 Redis 적재 */
    @PostMapping("/message-load")
    fun chatMessageLoad(@RequestBody request: MessageLoadRequest): Mono<Void> {
        log.debug("POST /chat/support/message-load userId={} conversationId={}", request.userId, request.conversationId)
        return conversationService.chatMessageLoad(
            userId = request.userId,
            conversationId = request.conversationId
        )
    }

    /** 해당 userId의 conversation 목록 (최신순) */
    @GetMapping("/conversations")
    fun listConversations(@RequestParam userId: String): Flux<Conversation> {
        log.debug("GET /chat/support/conversations userId={}", userId)
        return conversationService.chatLoad(userId)
    }

    /** 해당 대화의 메시지 목록. backed_up_at 있으면 PSQL, 없으면 Redis에서 조회 */
    @GetMapping("/conversations/{conversationId}/messages")
    fun getMessages(
        @RequestParam userId: String,
        @PathVariable conversationId: String
    ): Flux<ConversationService.MessageDto> {
        log.debug("GET /chat/support/conversations/{}/messages userId={}", conversationId, userId)
        return conversationService.getMessages(userId, conversationId)
    }
}
