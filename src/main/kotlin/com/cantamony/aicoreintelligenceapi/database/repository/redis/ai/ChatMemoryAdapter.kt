package com.cantamony.aicoreintelligenceapi.database.repository.redis.ai

import com.cantamony.aicoreintelligenceapi.database.entity.redis.ai.StoredChatMessage
import org.springframework.ai.chat.memory.ChatMemory
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.Message
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.data.redis.core.ReactiveRedisTemplate
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.time.Duration

private const val KEY_PREFIX = "ai:memory:"
private const val PENDING_IMAGE_KEYS_SUFFIX = ":pendingImageKeys"
private const val PENDING_IMAGE_KEYS_TTL_SECONDS = 60L

/**
 * Spring AI ChatMemory 구현체.
 * 대화별 Redis 키: ai:memory:{userId}:{conversationId} (List).
 * (서비스 계층에서 conversationId로 "userId:conversationId"를 전달)
 *
 * imageKeys: Spring AI는 param()을 Message metadata로 넘기지 않으므로, 채팅 전송 전에
 * ai:memory:{storageKey}:pendingImageKeys 로 저장해 두고 add() 시 첫 번째 UserMessage에 병합한다.
 */
@Component
class ChatMemoryAdapter(
    private val redisTemplate: ReactiveRedisTemplate<String, String>
) : ChatMemory {

    override fun add(conversationId: String, messages: List<Message>) {
        if (messages.isEmpty()) return
        val key = "$KEY_PREFIX$conversationId"
        val pendingKey = "$KEY_PREFIX$conversationId$PENDING_IMAGE_KEYS_SUFFIX"
        redisTemplate.opsForValue().getAndDelete(pendingKey)
            .map { it ?: "" }
            .defaultIfEmpty("")
            .flatMapMany { pendingStr ->
                val pendingImageKeys = pendingStr.split(",").map { it.trim() }.filter { it.isNotBlank() }
                var usedPending = false
                Flux.fromIterable(messages)
                    .map { msg ->
                        val role = if (msg is UserMessage) StoredChatMessage.Role.USER else StoredChatMessage.Role.ASSISTANT
                        val fromMetadata = (msg.metadata?.get("imageKeys") as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                        val imageKeys = if (msg is UserMessage && !usedPending && pendingImageKeys.isNotEmpty()) {
                            usedPending = true
                            pendingImageKeys
                        } else fromMetadata
                        StoredChatMessage(role = role, content = msg.text ?: "", imageKeys = imageKeys).toStorageString()
                    }
                    .flatMap { redisTemplate.opsForList().rightPush(key, it) }
            }
            .then()
            .subscribe()
    }

    override fun get(conversationId: String): List<Message> {
        val key = "$KEY_PREFIX$conversationId"
        val list = redisTemplate.opsForList()
            .range(key, 0, -1)
            .map { StoredChatMessage.Companion.fromStorageString(it) }
            .takeLast(DEFAULT_LAST_N)
            .collectList()
            .block() ?: emptyList()
        return list.map { stored ->
            if (stored.role == StoredChatMessage.Role.USER) {
                val metadata = if (stored.imageKeys.isEmpty()) emptyMap<String, Any>()
                else mapOf("imageKeys" to stored.imageKeys)
                UserMessage.builder().text(stored.content).metadata(metadata).build()
            } else {
                AssistantMessage(stored.content)
            }
        }
    }

    override fun clear(conversationId: String) {
        redisTemplate.delete("$KEY_PREFIX$conversationId").subscribe()
    }

    /**
     * 이 대화에 곧 추가될 UserMessage에 붙일 imageKeys.
     * add(conversationId, messages) 호출 시 첫 번째 UserMessage에 병합된다.
     * (Spring AI는 param()을 Message metadata로 넘기지 않아서 사용)
     */
    fun setPendingImageKeys(conversationId: String, imageKeys: List<String>): Mono<Void> {
        if (imageKeys.isEmpty()) return Mono.empty()
        val key = "$KEY_PREFIX$conversationId$PENDING_IMAGE_KEYS_SUFFIX"
        return redisTemplate.opsForValue()
            .set(key, imageKeys.joinToString(","), Duration.ofSeconds(PENDING_IMAGE_KEYS_TTL_SECONDS))
            .then()
    }

    companion object {
        private const val DEFAULT_LAST_N = 20
    }
}