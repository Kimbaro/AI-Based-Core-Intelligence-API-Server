package com.cantamony.aicoreintelligenceapi.database.entity.psql

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant

@Table("conversation_message")
data class ConversationMessage(
    @Id
    val id: Long? = null,
    @Column("conversation_id")
    val conversationId: Long,
    val role: String,
    val content: String,
    @Column("sequence_index")
    val sequenceIndex: Int,
    @Column("created_at")
    val createdAt: Instant = Instant.now()
)
