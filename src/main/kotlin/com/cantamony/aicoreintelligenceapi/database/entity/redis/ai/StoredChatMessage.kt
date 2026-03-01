package com.cantamony.aicoreintelligenceapi.database.entity.redis.ai

/**
 * Redis에 저장되는 대화 메시지 단위.
 * 확장 시 JSON 직렬화로 전환하거나 필드(예: timestamp, metadata) 추가 가능.
 */
data class StoredChatMessage(
    val role: Role,
    val content: String
) {
    enum class Role { USER, ASSISTANT }

    /** Redis List 저장 형식: "USER:content" / "ASSISTANT:content" */
    fun toStorageString(): String = "${role.name}:$content"

    companion object {
        fun fromStorageString(raw: String): StoredChatMessage {
            val parts = raw.split(":", limit = 2)
            val role = if (parts[0] == Role.USER.name) Role.USER else Role.ASSISTANT
            return StoredChatMessage(role = role, content = parts.getOrElse(1) { "" })
        }
    }
}