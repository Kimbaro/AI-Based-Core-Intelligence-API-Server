-- 채팅 불러오기 시 이미지를 대화 순서에 맞춰 배치하기 위한 image_keys 컬럼 추가
-- (Flyway 사용 시 자동 적용. 미사용 시 수동 실행: psql -f V1__add_conversation_message_image_keys.sql)
ALTER TABLE conversation_message ADD COLUMN IF NOT EXISTS image_keys TEXT NULL;
