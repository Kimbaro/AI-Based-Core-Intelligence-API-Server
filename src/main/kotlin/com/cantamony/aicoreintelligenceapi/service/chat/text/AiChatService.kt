package com.cantamony.aicoreintelligenceapi.service.chat.text

import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor
import org.springframework.ai.ollama.api.OllamaChatOptions
import org.springframework.stereotype.Service
import reactor.core.publisher.Flux

@Service
class AiChatService(chatClientBuilder: ChatClient.Builder) {

    // AI 모델의 페르소나를 설정.
    private val chatClient = chatClientBuilder
        .defaultSystem("당신은 사용자와 자유로운 대화를 진행하는 가장 소중한 동료이자, 가족, 친구인 AI 입니다.")
        .build()


    /**
     * 기능: 대화를 기억하지 않고 단편적인 대답을 수행합니다.
     * 추가 조건: 사족 금지, 추가 질문 금지, 정답만 즉시 출력.
     */
    fun chatStateless(bookmarkId: String, userMessage: String, temperature: Double?): Flux<String> {
        val options = OllamaChatOptions.builder()
            .temperature(temperature?.toDouble() ?: 0.4)
            .build()

        return this.chatClient.prompt()
            // 💡 이 메서드 호출 시에만 적용될 시스템 프롬프트를 주입합니다.
            .system("""
                사용자의 질문에 대해 추가적인 질문이나 대화를 유도하지 마십시오. 
                상대방의 대답을 요구하지 말고, 무조건 요청받은 결과와 정답만 간결하게 제공하십시오. 
                인사말이나 사족(예: '더 궁금한 게 있으신가요?')은 모두 생략하십시오.
            """.trimIndent())
            .user(userMessage)
            .options(options)
            .stream()
            .content()
    }

}