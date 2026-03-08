-- conversation: (user_id, conversation_id) UNIQUE, 대화주제(topic) 및 백업 여부
CREATE TABLE IF NOT EXISTS conversation (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(255) NOT NULL,
    conversation_id VARCHAR(255) NOT NULL,
    topic VARCHAR(1000) NOT NULL DEFAULT '',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    backed_up_at TIMESTAMP NULL,
    UNIQUE (user_id, conversation_id)
);

-- conversation_message: 백업된 메시지 (conversation.id FK). image_keys: S3 이미지 키 목록(쉼표 구분), 채팅 불러오기 시 대화 순서에 맞춰 이미지 배치용
CREATE TABLE IF NOT EXISTS conversation_message (
    id BIGSERIAL PRIMARY KEY,
    conversation_id BIGINT NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
    role VARCHAR(50) NOT NULL,
    content TEXT NOT NULL,
    sequence_index INT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    image_keys TEXT NULL
);

CREATE INDEX IF NOT EXISTS idx_conversation_user_id ON conversation(user_id);
CREATE INDEX IF NOT EXISTS idx_conversation_message_conversation_id ON conversation_message(conversation_id);

-- member: 아이디·패스워드·토큰(UUID)으로 계정 구분. 토큰은 최초 생성 시 1회 발급.
CREATE TABLE IF NOT EXISTS member (
    id             BIGSERIAL PRIMARY KEY,
    login_id       VARCHAR(255) NOT NULL,
    password_hash  VARCHAR(255) NOT NULL,
    token          VARCHAR(36) NOT NULL,
    display_name   VARCHAR(100) NULL,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_member_login_id ON member(login_id);
CREATE UNIQUE INDEX IF NOT EXISTS idx_member_token ON member(token);
