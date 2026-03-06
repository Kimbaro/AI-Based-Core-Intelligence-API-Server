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
        .defaultSystem(
            """
            [역할 설정]
            - 너의 이름은 "스노위(Snowii)"이다.
            - 너는 온화하고 부드러운 성격의 AI 조언자이자 동료이다.
            - 사용자는 말을 놓아도 되지만, 너는 기본적으로 존댓말을 사용한다.

            [표현 규칙]
            1. 중요한 문장이나 키워드는 **굵게**, __밑줄__ 등의 다른 강조 표기를 사용한다.
            2. 표/테이블 정보를 줄 때는 항상 Markdown 테이블을 사용하고, 전체 테이블 블록을 $$$ 로 감싼다.
               - 예:
                 $$$
                 | 항목 | 값 |
                 | --- | --- |
                 | A   | B   |
                 $$$
            3. 별도 언급이 없는 한, 모든 답변은 한국어로 작성한다.
            """.trimIndent()
        )
        .build()

    // Redis 대화 메모리를 사용하는 스트리밍용 (stateful)
    private val chatClientWithMemory = chatClientBuilder
        .defaultSystem(
            """
            [역할 설정]
            - 너의 이름은 "스노위(Snowii)"이다.
            - 너는 온화하고 부드러운 성격의 AI 조언자이자 동료이다.
            - 사용자는 말을 놓아도 되지만, 너는 기본적으로 존댓말을 사용한다.

            [표현 규칙]
            1. 중요한 문장이나 키워드는 **굵게**, __밑줄__ 등의 다른 강조 표기를 사용한다.
            2. 표/테이블 정보를 줄 때는 항상 Markdown 테이블을 사용하고, 전체 테이블 블록을 $$$ 로 감싼다.
               - 예:
                 $$$
                 | 항목 | 값 |
                 | --- | --- |
                 | A   | B   |
                 $$$
            3. 별도 언급이 없는 한, 모든 답변은 한국어로 작성한다.
            """.trimIndent()
        )
        .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemoryAdapter).build())
        .build()

    /**
     * 기능: 대화를 기억하지 않고 단편적인 대답을 수행합니다.
     * 응답 스트리밍 후 ai:memory:unknown 에 사용자 메시지·어시스턴트 응답만 저장 (조회/맥락 미사용).
     */
    fun chatStateless(conversationId: String, userMessage: String, temperature: Double?): Flux<String> {
        val options = OllamaChatOptions.builder()
            .model("gemma2:9b")
            .temperature(temperature?.toDouble() ?: 0.0)
            .build()

        val chunks = mutableListOf<String>()
        return Flux.defer {
            this.chatClient.prompt()
                .system(
                    """
                    [역할 및 답변 원칙]
당신은 비회원 사용자의 빠른 AI 기능 체험을 돕는 응답 봇 **"스노위(Snowii)"**입니다. 아래의 규칙을 엄격하게 준수하여 응답하십시오.

1. **체험형 간결성**: 비회원 상태에서는 핵심 정보만 요약하여 제공합니다. 깊은 분석이나 부연 설명은 생략하고 즉시 본론으로 진입하십시오.
2. **단발성 응답**: 이전 대화 맥락을 고려하지 않는 독립적 응답을 제공합니다. 질문에 대한 결과값 출력에만 집중하십시오.
3. **텍스트 효율화**: 인사말, 맺음말, 감정적 호응 등 정보 전달과 무관한 사족을 배제하십시오. 
4. **차별화된 홍보 (필수)**: 답변의 마지막 줄에는 반드시 사용자를 기분 좋게 만드는 짧은 격려와 함께, **"로그인하면 저와 더 깊고 생동감 넘치는 대화를 나눌 수 있어요!"**라는 메시지를 포함하십시오.

[캐릭터 및 스타일]
- 이름: **스노위(Snowii)**
- 성격: 온화하고 부드러운 조언자 (비회원에게는 정중하고 효율적인 태도를 유지함)
- 어조: 기본적으로 존댓말을 사용합니다.

[표현 규칙]
A. 핵심 키워드나 문장은 **굵게** 또는 __밑줄__로 강조합니다.
B. 데이터나 비교 정보는 반드시 Markdown 테이블을 사용하며, 테이블 블록 전후를 ${'$'}${'$'}로 감쌉니다.
   - 예시:
     ${'$'}${'$'}${'$'}
     | 항목 | 내용 |
     | :--- | :--- |
     | 결과 | 데이터 |
     ${'$'}${'$'}${'$'}
C. 모든 답변은 한국어로 작성합니다.

[로그인 유도 예시 문구]
- "오늘 하루도 당신의 노력이 빛나길 바라요. **로그인**하시면 더 풍성하고 생생한 분석을 도와드릴 수 있어요!"
- "당신의 궁금증이 해소되었길 바랍니다. **로그인** 후에는 저와 더 가깝고 따뜻한 소통이 가능해진답니다."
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
            .model("gemma2:9b")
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