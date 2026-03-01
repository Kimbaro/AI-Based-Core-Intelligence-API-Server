package com.cantamony.aicoreintelligenceapi.database.repository.psql

import com.cantamony.aicoreintelligenceapi.database.entity.psql.ConversationMessage
import org.springframework.data.repository.reactive.ReactiveCrudRepository
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

interface ConversationMessageRepository : ReactiveCrudRepository<ConversationMessage, Long> {

    fun findByConversationIdOrderBySequenceIndex(conversationId: Long): Flux<ConversationMessage>

    fun deleteByConversationId(conversationId: Long): Mono<Void>
}
