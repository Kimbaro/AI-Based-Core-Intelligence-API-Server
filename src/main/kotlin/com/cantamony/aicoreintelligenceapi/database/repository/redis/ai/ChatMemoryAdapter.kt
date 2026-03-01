package com.cantamony.aicoreintelligenceapi.database.repository.redis.ai

import com.cantamony.aicoreintelligenceapi.database.entity.redis.ai.StoredChatMessage
import org.springframework.ai.chat.memory.ChatMemory
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.Message
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.data.redis.core.ReactiveRedisTemplate
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux

private const val KEY_PREFIX = "ai:memory:"

/**
 * Spring AI ChatMemory 구현체.
 * 대화별 Redis 키: ai:memory:{userId}:{conversationId} (List).
 * (서비스 계층에서 conversationId로 "userId:conversationId"를 전달)
 */
@Component
class ChatMemoryAdapter(
    private val redisTemplate: ReactiveRedisTemplate<String, String>
) : ChatMemory {

    override fun add(conversationId: String, messages: List<Message>) {
        if (messages.isEmpty()) return
        val key = "$KEY_PREFIX$conversationId"
        Flux.fromIterable(messages)
            .map { msg ->
                val role = if (msg is UserMessage) StoredChatMessage.Role.USER else StoredChatMessage.Role.ASSISTANT
                StoredChatMessage(role = role, content = msg.text ?: "").toStorageString()
            }
            .flatMap { redisTemplate.opsForList().rightPush(key, it) }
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
            if (stored.role == StoredChatMessage.Role.USER) UserMessage(stored.content)
            else AssistantMessage(stored.content)
        }
    }

    override fun clear(conversationId: String) {
        redisTemplate.delete("$KEY_PREFIX$conversationId").subscribe()
    }

    companion object {
        private const val DEFAULT_LAST_N = 20
    }
}