package com.cantamony.aicoreintelligenceapi.database.entity.redis.ai

/**
 * Redis에 저장되는 대화 메시지 단위.
 * imageKeys: 해당 메시지에 첨부된 이미지 S3 키 목록. 채팅 불러오기 시 동일 순서로 이미지 배치용.
 */
data class StoredChatMessage(
    val role: Role,
    val content: String,
    val imageKeys: List<String> = emptyList()
) {
    enum class Role { USER, ASSISTANT }

    /**
     * Redis 저장 형식: "USER:content" (구 형식) 또는 "USER|||content|||key1,key2" (imageKeys 포함).
     * content에 "|||"가 포함될 수 있으므로 구 형식은 첫 ":" 한 번만 split.
     */
    fun toStorageString(): String {
        if (imageKeys.isEmpty()) return "${role.name}:$content"
        return "${role.name}|||$content|||${imageKeys.joinToString(",")}"
    }

    companion object {
        private const val DELIM = "|||"

        fun fromStorageString(raw: String): StoredChatMessage {
            if (!raw.contains(DELIM)) {
                val parts = raw.split(":", limit = 2)
                val role = if (parts[0] == Role.USER.name) Role.USER else Role.ASSISTANT
                return StoredChatMessage(role = role, content = parts.getOrElse(1) { "" })
            }
            val parts = raw.split(DELIM)
            val role = if (parts.getOrElse(0) { "" } == Role.USER.name) Role.USER else Role.ASSISTANT
            val content = parts.getOrElse(1) { "" }
            val imageKeys = parts.getOrElse(2) { "" }.split(",").map { it.trim() }.filter { it.isNotBlank() }
            return StoredChatMessage(role = role, content = content, imageKeys = imageKeys)
        }
    }
}