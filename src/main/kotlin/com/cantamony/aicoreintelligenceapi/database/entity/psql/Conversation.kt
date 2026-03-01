package com.cantamony.aicoreintelligenceapi.database.entity.psql

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant

@Table("conversation")
data class Conversation(
    @Id
    val id: Long? = null,
    @Column("user_id")
    val userId: String,
    @Column("conversation_id")
    val conversationId: String,
    val topic: String,
    @Column("created_at")
    val createdAt: Instant = Instant.now(),
    @Column("backed_up_at")
    val backedUpAt: Instant? = null
)
