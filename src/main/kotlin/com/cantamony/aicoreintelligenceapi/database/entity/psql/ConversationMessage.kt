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
    val createdAt: Instant = Instant.now(),
    /** S3 이미지 키 목록 (쉼표 구분). 채팅 불러오기 시 대화 순서에 맞춰 이미지 배치용 */
    @Column("image_keys")
    val imageKeys: String? = null
)
