-- 회원 테이블: 아이디·패스워드·토큰(UUID). 토큰은 최초 생성 시 1회 발급.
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
