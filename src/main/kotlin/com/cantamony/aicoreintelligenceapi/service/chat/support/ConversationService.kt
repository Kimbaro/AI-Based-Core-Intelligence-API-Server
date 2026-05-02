package com.cantamony.aicoreintelligenceapi.service.chat.support

import com.cantamony.aicoreintelligenceapi.database.entity.psql.Conversation
import com.cantamony.aicoreintelligenceapi.database.entity.psql.ConversationMessage
import com.cantamony.aicoreintelligenceapi.database.repository.psql.ConversationMessageRepository
import com.cantamony.aicoreintelligenceapi.database.repository.psql.ConversationRepository
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.ollama.api.OllamaChatOptions
import org.springframework.data.redis.core.ReactiveRedisTemplate
import org.springframework.stereotype.Service
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import java.time.Instant

private const val REDIS_KEY_PREFIX = "ai:memory:"

@Service
class ConversationService(
    private val conversationRepository: ConversationRepository,
    private val conversationMessageRepository: ConversationMessageRepository,
    private val redisTemplate: ReactiveRedisTemplate<String, String>,
    chatClientBuilder: ChatClient.Builder
) {
    private val summaryClient: ChatClient = chatClientBuilder.build()

    /**
     * 첫 대화 시작: firstMessage를 LLM으로 한 문장 요약 후 conversation INSERT.
     */
    fun startConversation(userId: String, conversationId: String, firstMessage: String): Mono<Conversation> {
        return summarizeForTopic(firstMessage)
            .flatMap { topic ->
                conversationRepository.save(
                    Conversation(
                        userId = userId,
                        conversationId = conversationId,
                        topic = topic,
                        createdAt = Instant.now(),
                        backedUpAt = null
                    )
                )
            }
    }

    /*주체도출*/
    private fun summarizeForTopic(message: String): Mono<String> {
        val options = OllamaChatOptions.builder()
            .model("gemma4:e2b")
            .temperature(0.1)
            .build()
        return Mono.fromCallable {
            summaryClient.prompt()
                .system(
                    """
    [강제]
    1. 요약해서만 답장하세요. 
    2. 최대 20자까지 가능합니다. 
    3. '...와 관련된 내용'으로 끝납니다.
""".trimIndent()
                )
                .user(message)
                .options(options)
                .call()
                .content()
                ?: ""
        }
            .subscribeOn(Schedulers.boundedElastic())
            .map { it.trim().take(1000) }
            .onErrorResume { _: Throwable -> Mono.just(message.take(200)) }
    }

    /**
     * 해당 사용자 대화 토픽만 조회 (userId, conversationId, topic). 메시지/Redis 적재 없음.
     */
    fun chatLoad(userId: String): Flux<Conversation> {
        return conversationRepository.findByUserIdOrderByCreatedAtDesc(userId)
    }

    /**
     * 해당 대화 메시지를 PSQL에서 조회 후 Redis에 적재. 이후 chatStream으로 이어가기 가능.
     */
    fun chatMessageLoad(userId: String, conversationId: String): Mono<Void> {
        val redisKey = "$REDIS_KEY_PREFIX$userId:$conversationId"
        return conversationRepository.findByUserIdAndConversationId(userId, conversationId)
            .flatMap { conv ->
                conversationMessageRepository.findByConversationIdOrderBySequenceIndex(conv.id!!)
                    .map { msg ->
                        val keys = msg.imageKeys?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList()
                        com.cantamony.aicoreintelligenceapi.database.entity.redis.ai.StoredChatMessage(
                            role = com.cantamony.aicoreintelligenceapi.database.entity.redis.ai.StoredChatMessage.Role.valueOf(msg.role.uppercase()),
                            content = msg.content,
                            imageKeys = keys
                        ).toStorageString()
                    }
                    .collectList()
                    .flatMap { entries ->
                        if (entries.isEmpty()) Mono.empty<Void>()
                        else redisTemplate.delete(redisKey)
                            .then(
                                Flux.fromIterable(entries)
                                    .flatMap { redisTemplate.opsForList().rightPush(redisKey, it) }.then()
                            )
                    }
            }
            .then()
    }

    /**
     * 해당 대화 메시지 목록. backed_up_at 있으면 PSQL, 없으면 Redis에서 조회.
     */
    fun getMessages(userId: String, conversationId: String): Flux<MessageDto> {
        return conversationRepository.findByUserIdAndConversationId(userId, conversationId)
            .flatMapMany { conv ->
                if (conv.backedUpAt != null) {
                    conversationMessageRepository.findByConversationIdOrderBySequenceIndex(conv.id!!)
                        .map { msg ->
                            val keys = msg.imageKeys?.split(",")?.map { it.trim() }?.filter { it.isNotBlank() } ?: emptyList()
                            MessageDto(msg.role, msg.content, keys)
                        }
                } else {
                    val redisKey = "$REDIS_KEY_PREFIX$userId:$conversationId"
                    redisTemplate.opsForList().range(redisKey, 0, -1)
                        .map { raw ->
                            val stored = com.cantamony.aicoreintelligenceapi.database.entity.redis.ai.StoredChatMessage.fromStorageString(raw)
                            MessageDto(stored.role.name, stored.content, stored.imageKeys)
                        }
                }
            }
    }

    /**
     * unknown(state-less)용 conversation 1건 확보. 없으면 생성 후 반환.
     */
    fun ensureUnknownConversation(): Mono<Conversation> {
        return conversationRepository.findByUserIdAndConversationId(UNKNOWN_USER_ID, UNKNOWN_CONVERSATION_ID)
            .switchIfEmpty(
                conversationRepository.save(
                    Conversation(
                        userId = UNKNOWN_USER_ID,
                        conversationId = UNKNOWN_CONVERSATION_ID,
                        topic = "비회원 단발 대화",
                        createdAt = Instant.now(),
                        backedUpAt = null
                    )
                )
            )
    }

    data class MessageDto(val role: String, val content: String, val imageKeys: List<String> = emptyList())

    companion object {
        const val UNKNOWN_USER_ID = "unknown"
        const val UNKNOWN_CONVERSATION_ID = "unknown"
    }
}
