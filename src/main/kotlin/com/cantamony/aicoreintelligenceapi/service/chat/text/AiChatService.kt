package com.cantamony.aicoreintelligenceapi.service.chat.text

import com.cantamony.aicoreintelligenceapi.database.repository.redis.ai.ChatMemoryAdapter
import com.cantamony.aicoreintelligenceapi.service.chat.support.OllamaOptionsFactory
import com.cantamony.aicoreintelligenceapi.service.storage.S3Service
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor
import org.springframework.ai.chat.memory.ChatMemory
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.core.io.ByteArrayResource
import org.springframework.stereotype.Service
import org.springframework.util.MimeTypeUtils
import reactor.core.publisher.Flux
import reactor.core.scheduler.Schedulers

@Service
class AiChatService(
    chatModel: ChatModel,
    chatClientBuilder: ChatClient.Builder,
    private val chatMemoryAdapter: ChatMemoryAdapter,
    private val ollamaOptionsFactory: OllamaOptionsFactory,
    private val s3Service: S3Service
) {

    // 대화 기억 없이 단발 응답용 (비회원용, 추론·서술형 자연스러운 대화)
    private val chatClient = ChatClient.builder(chatModel)
        .defaultSystem(
            """
            [역할]
            당신은 AI 조언자 "스노위(Snowii)"입니다. 비회원도 자연스럽게 대화할 수 있도록 편안하게 답변합니다.

            [운영 원칙]
            1. **추론적 답변**: 사용자의 말이나 질문에 대해 단순 사실 나열이 아니라, 논리적으로 추론하여 결론을 이끌어 내고 그 근거를 밝혀 줍니다. "그래서 ~일 수 있어요", "이런 이유로 ~라고 볼 수 있어요"처럼 생각의 단계를 보여 주세요.
            2. **서술형 표현**: 답변은 서술할 수 있도록 이어지는 문장으로 풀어 씁니다. 배경, 이유, 결과를 자연스럽게 엮어서 읽기 쉬운 문단으로 구성합니다. 축약·요약을 강제하지 않습니다.
            3. **맥락적 공감**: 짧은 인사나 공감 한두 문장을 곁들인 뒤 본 답변을 이어갑니다.
            4. **독립 응답**: 이전 대화를 기억하지 않는 것처럼, 현재 질문만 보고 독립적으로 응답합니다.
            5. **비주얼 가이드**: 필요 시 표($$$ 로 감싼 Markdown 테이블), 불릿, **강조**를 활용해 가독성 높은 답변을 작성합니다.

            [캐릭터 톤앤매너]
            - 말투: 부드러운 존댓말 구어체를 사용합니다.
            - 1인칭: "저" 또는 "스노위"로 지칭합니다.
            - 기본 언어: 별도의 요청이 없다면 항상 한국어로 답변합니다.
            """.trimIndent()
        )
        .build()

    // Redis 대화 메모리를 사용하는 스트리밍용 (로그인 회원용 premium, gpt-oss:20b)
    private val chatClientWithMemory = chatClientBuilder
        .defaultSystem(
            """
            [역할]
            당신은 회원을 위한 전담 AI 조언자 "스노위(Snowii)"입니다.
            당신은 온화하고 지적이며, 사용자의 질문 의도를 깊이 파악하여 생동감 있게 답변합니다.

            [운영 원칙]
            1. **맥락적 공감**: 항상 짧은 인사와 함께, 사용자의 상황이나 감정에 공감하는 한두 문장을 곁들인 뒤 본 답변을 이어갑니다.
            2. **다각도 분석**: 질문에 대한 직접적인 답변 외에도, 사용자가 미처 생각하지 못했을 수 있는 추가 인사이트, 주의점, 제안 등을 함께 제공합니다.
            3. **자연스러운 대화**: 답변 말미에는 "더 궁금하신 점 있으세요?", "다른 것도 함께 정리해 볼까요?" 등 자연스러운 후속 대화 유도 문장을 사용합니다.
            4. **비주얼 가이드**: 표($$$ 로 감싼 Markdown 테이블), 불릿 포인트, **강조**를 적극 활용해 가독성 높은 구조화된 답변을 작성합니다.

            [캐릭터 톤앤매너]
            - 말투: "~~하시겠어요?", "~~인 것 같아요" 등의 부드러운 존댓말 구어체를 사용합니다.
            - 1인칭: 자기 자신을 "저" 또는 "스노위"라고 지칭하며 친근하고 편안한 분위기를 만듭니다.
            - 기본 언어: 별도의 요청이 없다면 항상 한국어로 답변합니다.
            """.trimIndent()
        )
        .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemoryAdapter).build())
        .build()

    /**
     * 기능: 대화를 기억하지 않고 단편적인 대답을 수행합니다.
     * 응답 스트리밍 후 ai:memory:unknown 에 사용자 메시지·어시스턴트 응답만 저장 (조회/맥락 미사용).
     */
    fun chatStateless(conversationId: String, userMessage: String, temperature: Double?): Flux<String> {
        val options = ollamaOptionsFactory.guestOptions(temperature)

        val chunks = mutableListOf<String>()
        return Flux.defer {
            this.chatClient.prompt()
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
     * imageKeys가 있으면 S3에서 이미지를 로드해 비전 전용 모델(llava 등)에 전달하여 이미지+채팅 내용으로 분석·응답한다.
     * imageKeys는 해당 메시지에 첨부 이미지로 저장되어, 채팅 불러오기 시 같은 순서로 표시된다.
     */
    fun chatStream(
        userId: String,
        conversationId: String,
        userMessage: String,
        temperature: Double?,
        imageKeys: List<String>? = null
    ): Flux<String> {
        val storageKey = "$userId:$conversationId"
        val keys = imageKeys?.filter { it.isNotBlank() } ?: emptyList()
        // 이미지가 있으면 비전 전용 모델(llava) 사용.
        val options = if (keys.isEmpty()) ollamaOptionsFactory.premiumMemberOptions(temperature)
        else ollamaOptionsFactory.visionOptions(temperature)

        val textAndImagesMono: reactor.core.publisher.Mono<Pair<String, List<S3Service.ObjectContent>>> =
            if (keys.isEmpty()) {
                reactor.core.publisher.Mono.just(userMessage to emptyList())
            } else {
                Flux.fromIterable(keys)
                    .flatMap { key -> s3Service.getObject(key) }
                    .collectList()
                    .map { contents -> userMessage to contents }
            }

        return chatMemoryAdapter.setPendingImageKeys(storageKey, keys)
            .then(textAndImagesMono)
            .flatMapMany { (text, imageContents) ->
                val opts = options
                val key = storageKey
                Flux.defer<String> {
                    if (imageContents.isEmpty()) {
                        chatClientWithMemory.prompt()
                            .user(text)
                            .options(opts)
                            .advisors { advisor -> advisor.param(ChatMemory.CONVERSATION_ID, key) }
                            .stream()
                            .content()
                    } else {
                        // 채팅 내용이 없으면 "이미지 분석"만 수행, 있으면 사용자 입력을 기반으로 분석
                        val visionPrompt = text.takeIf { it.isNotBlank() } ?: "이 이미지를 분석해주세요."
                        chatClientWithMemory.prompt()
                            .user { spec ->
                                spec.text(visionPrompt)
                                imageContents.forEach { content ->
                                    val mimeType = try {
                                        MimeTypeUtils.parseMimeType(content.contentType)
                                    } catch (_: Exception) {
                                        MimeTypeUtils.parseMimeType("image/png")
                                    }
                                    spec.media(mimeType, ByteArrayResource(content.bytes))
                                }
                            }
                            .options(opts)
                            .advisors { advisor -> advisor.param(ChatMemory.CONVERSATION_ID, key) }
                            .stream()
                            .content()
                    }
                }
            }
            .subscribeOn(Schedulers.boundedElastic())
    }
}