package com.cantamony.aicoreintelligenceapi.controller.chat

import com.cantamony.aicoreintelligenceapi.service.chat.text.AiChatService
import org.springframework.ai.chat.client.ChatClient
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import reactor.core.publisher.Flux

@RestController
@RequestMapping("/chat")
class AiController(private val aiChatService: AiChatService) {
    data class ChatRequest(
        val message: String,
        val temperature: Double? = null
    )

    // SSE(Server-Sent Events) 스트리밍 응답 설정
    @PostMapping(value = ["/state-less"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessageStream(
        @RequestBody request: ChatRequest
    ): Flux<String> {
        return aiChatService.chatStateless(
            bookmarkId = "",
            userMessage = request.message,
            temperature = request.temperature
        )
    }
}