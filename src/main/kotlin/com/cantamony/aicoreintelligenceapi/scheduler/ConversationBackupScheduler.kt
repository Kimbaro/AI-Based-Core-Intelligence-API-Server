package com.cantamony.aicoreintelligenceapi.scheduler

import com.cantamony.aicoreintelligenceapi.database.entity.psql.ConversationMessage
import com.cantamony.aicoreintelligenceapi.database.entity.redis.ai.StoredChatMessage
import com.cantamony.aicoreintelligenceapi.database.repository.psql.ConversationMessageRepository
import com.cantamony.aicoreintelligenceapi.database.repository.psql.ConversationRepository
import com.cantamony.aicoreintelligenceapi.service.chat.support.ConversationService
import org.springframework.data.redis.core.ReactiveRedisTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.time.Instant

private const val REDIS_KEY_PREFIX = "ai:memory:"
private const val REDIS_KEY_UNKNOWN = "ai:memory:unknown"

@Component
class ConversationBackupScheduler(
    private val conversationRepository: ConversationRepository,
    private val conversationMessageRepository: ConversationMessageRepository,
    private val conversationService: ConversationService,
    private val redisTemplate: ReactiveRedisTemplate<String, String>
) {

    @Scheduled(cron = "\${app.backup.cron:0 0 2 * * ?}")
    fun backupConversationsOlderThanOneDay() {
        conversationRepository.findConversationsOlderThanOneDayNotBackedUp()
            .flatMap { conv ->
                val redisKey = "$REDIS_KEY_PREFIX${conv.userId}:${conv.conversationId}"
                redisTemplate.opsForList().range(redisKey, 0, -1)
                    .map { StoredChatMessage.fromStorageString(it) }
                    .collectList()
                    .flatMap { messages ->
                        if (messages.isEmpty()) {
                            conversationRepository.save(conv.copy(backedUpAt = Instant.now()))
                        } else {
                            Flux.fromIterable(messages)
                                .index()
                                .flatMap { tuple ->
                                    val msg = tuple.t2
                                    val imageKeysStr = if (msg.imageKeys.isEmpty()) null else msg.imageKeys.joinToString(",")
                                    conversationMessageRepository.save(
                                        ConversationMessage(
                                            conversationId = conv.id!!,
                                            role = msg.role.name,
                                            content = msg.content,
                                            sequenceIndex = tuple.t1.toInt(),
                                            imageKeys = imageKeysStr
                                        )
                                    )
                                }
                                .then(conversationRepository.save(conv.copy(backedUpAt = Instant.now())))
                        }
                    }
            }
            .onErrorContinue { t, _ -> /* log and skip */ }
            .subscribe()
    }

    /** unknown(state-less) 메시지를 1시간 주기로 Redis → PSQL 백업 (전체 스냅샷 갱신) */
    @Scheduled(cron = "\${app.backup.unknown-cron:0 0 * * * ?}")
    fun backupUnknownConversation() {
        redisTemplate.opsForList().size(REDIS_KEY_UNKNOWN)
            .filter { it > 0 }
            .flatMap {
                conversationService.ensureUnknownConversation()
                    .flatMap { conv ->
                        conversationMessageRepository.deleteByConversationId(conv.id!!)
                            .then(
                                redisTemplate.opsForList().range(REDIS_KEY_UNKNOWN, 0, -1)
                                    .map { StoredChatMessage.fromStorageString(it) }
                                    .collectList()
                            )
                            .flatMap { messages ->
                                if (messages.isEmpty()) Mono.just(conv)
                                else Flux.fromIterable(messages)
                                    .index()
                                    .flatMap { tuple ->
                                        val msg = tuple.t2
                                        val imageKeysStr = if (msg.imageKeys.isEmpty()) null else msg.imageKeys.joinToString(",")
                                        conversationMessageRepository.save(
                                            ConversationMessage(
                                                conversationId = conv.id!!,
                                                role = msg.role.name,
                                                content = msg.content,
                                                sequenceIndex = tuple.t1.toInt(),
                                                imageKeys = imageKeysStr
                                            )
                                        )
                                    }
                                    .then(Mono.just(conv))
                            }
                            .flatMap { conv ->
                                conversationRepository.save(conv.copy(backedUpAt = Instant.now()))
                            }
                    }
            }
            .onErrorResume { Mono.empty() }
            .subscribe()
    }
}
