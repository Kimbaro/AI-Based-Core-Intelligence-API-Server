package com.cantamony.aicoreintelligenceapi.database.repository.psql

import com.cantamony.aicoreintelligenceapi.database.entity.psql.Conversation
import org.springframework.data.r2dbc.repository.Query
import org.springframework.data.repository.reactive.ReactiveCrudRepository
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

interface ConversationRepository : ReactiveCrudRepository<Conversation, Long> {

    fun findByUserIdOrderByCreatedAtDesc(userId: String): Flux<Conversation>

    fun findByUserIdAndConversationId(userId: String, conversationId: String): Mono<Conversation>

    @Query(
        "SELECT * FROM conversation WHERE created_at < NOW() - INTERVAL '1 day' AND backed_up_at IS NULL"
    )
    fun findConversationsOlderThanOneDayNotBackedUp(): Flux<Conversation>
}
