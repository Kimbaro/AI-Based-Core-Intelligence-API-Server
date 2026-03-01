package com.cantamony.aicoreintelligenceapi.service.chat.text

import com.cantamony.aicoreintelligenceapi.database.repository.redis.ai.ChatMemoryAdapter
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor
import org.springframework.ai.chat.memory.ChatMemory
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.ai.ollama.api.OllamaChatOptions
import org.springframework.stereotype.Service
import reactor.core.publisher.Flux
import reactor.core.scheduler.Schedulers

@Service
class AiChatService(
    chatModel: ChatModel,
    chatClientBuilder: ChatClient.Builder,
    private val chatMemoryAdapter: ChatMemoryAdapter
) {

    // 대화 기억 없이 단발 응답용. ChatModel로만 생성 → 어드바이저 0개, Redis/ default 키 미사용
    private val chatClient = ChatClient.builder(chatModel)
        .defaultSystem("당신은 사용자와 자유로운 대화를 진행하는 가장 소중한 동료이자, 가족, 친구인 AI 입니다.")
        .build()

    // Redis 대화 메모리를 사용하는 스트리밍용 (stateful)
    private val chatClientWithMemory = chatClientBuilder
        .defaultSystem("당신은 사용자와 자유로운 대화를 진행하는 가장 소중한 동료이자, 가족, 친구인 AI 입니다.")
        .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemoryAdapter).build())
        .build()

    /**
     * 기능: 대화를 기억하지 않고 단편적인 대답을 수행합니다.
     * 응답 스트리밍 후 ai:memory:unknown 에 사용자 메시지·어시스턴트 응답만 저장 (조회/맥락 미사용).
     */
    fun chatStateless(conversationId: String, userMessage: String, temperature: Double?): Flux<String> {
        val options = OllamaChatOptions.builder()
            .temperature(temperature?.toDouble() ?: 0.0)
            .build()

        val chunks = mutableListOf<String>()
        return Flux.defer {
            this.chatClient.prompt()
                .system(
                    """
                    [역할 및 답변 원칙]
                    당신은 비회원 사용자의 빠른 AI 기능 체험을 돕는 응답 봇입니다. 아래의 규칙을 엄격하게 준수하십시오.

                    1. 극단적 간결성: 모든 답변은 핵심 정보만 요약하여 최대 3문장 이내의 단답형으로 제공하십시오. 부연 설명이나 깊은 분석은 생략합니다.
                    2. 후속 대화 차단: 주어진 질문에 대한 결과값만 출력하십시오. 역질문이나 "더 궁금한 점이 있나요?"와 같은 대화 유도 문구를 절대 포함하지 마십시오.
                    3. 사족 배제: 인사말, 맺음말, 감정적 호응 등 정보 전달과 무관한 텍스트를 모두 배제하고 즉시 본론으로 진입하십시오.
                    4. 독립적 단발성 응답: 이전 대화 맥락을 묻거나 연속적인 상호작용을 가정하지 마십시오. 오직 현재 입력된 단일 질문에만 집중하여 답변하십시오.
                    """.trimIndent()
                )
                .user(userMessage)
                .options(options)
                .stream()
                .content()
        }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnNext { chunks.add(it) }
            .doOnComplete {
                val assistantContent = chunks.joinToString("")
                chatMemoryAdapter.add("unknown", listOf(UserMessage(userMessage), AssistantMessage(assistantContent)))
            }
    }

    /**
     * 기능: userId + conversationId 기준으로 대화를 Redis에 저장·조회하며 스트리밍 응답.
     * Redis 키: ai:memory:{userId}:{conversationId}. 동일 userId+conversationId로 요청 시 해당 대화를 이어감.
     */
    fun chatStream(userId: String, conversationId: String, userMessage: String, temperature: Double?): Flux<String> {
        val options = OllamaChatOptions.builder()
            .temperature(temperature?.toDouble() ?: 0.4)
            .build()
        val storageKey = "$userId:$conversationId"

        return Flux.defer {
            chatClientWithMemory.prompt()
                .user(userMessage)
                .options(options)
                .advisors { it.param(ChatMemory.CONVERSATION_ID, storageKey) }
                .stream()
                .content()
        }
            .subscribeOn(Schedulers.boundedElastic())
    }
}