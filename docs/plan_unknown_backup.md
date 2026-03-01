# Unknown(State-less) 메시지 백업 계획

## 목표

- State-less 요청으로 Redis `ai:memory:unknown`에 쌓인 메시지도 PostgreSQL에 백업한다.
- **unknown 전용 계정**과 **conversationId**, **msgId**를 구성해 기존 `conversation` / `conversation_message` 구조로 저장한다.

---

## 1. 식별자 정책

| 항목 | 값 | 비고 |
|------|-----|------|
| **userId** | `"unknown"` | 비회원/state-less 전용 고정 계정 |
| **conversationId** | `"unknown"` | Redis 키 `ai:memory:unknown`과 1:1 대응 |
| **msgId** | `conversation_message.id` | PK, DB 저장 시 자동 부여. API에서 필요 시 노출 가능 |

- Redis 키는 현재와 동일하게 `ai:memory:unknown` 유지 (변경 없음).
- PSQL에는 `conversation` 1건 (user_id=`unknown`, conversation_id=`unknown`)과 그에 속한 `conversation_message` N건으로 저장.

---

## 2. conversation 행 확보

- **unknown용 conversation**이 없으면 백업 시점에 한 건 생성한다.
- 컬럼 예: `user_id='unknown'`, `conversation_id='unknown'`, `topic='비회원 단발 대화'`, `backed_up_at=null` (최초).
- 구현: `ConversationService.ensureUnknownConversation()`  
  - `findByUserIdAndConversationId("unknown", "unknown")`  
  - 없으면 `save(Conversation(userId="unknown", conversationId="unknown", topic="비회원 단발 대화", ...))`  
  - 반환: `Mono<Conversation>` (기존 행 또는 새로 저장한 행).

---

## 3. 백업 방식 (unknown 전용)

- **대상**: Redis `ai:memory:unknown` List 전체.
- **실행 시점**: unknown 전용 **1시간 주기** (`app.backup.unknown-cron`, 기본값 `0 0 * * * ?`). 일반 대화 백업(매일 새벽 2시)과 별도 스케줄.
- **로직**  
  1. `ai:memory:unknown`에 데이터가 있는지 확인 (예: `LLEN` > 0).  
  2. 없으면 skip.  
  3. 있으면:  
     - `ensureUnknownConversation()`로 unknown용 conversation 1건 확보.  
     - 해당 `conversation.id`에 대해 **기존** `conversation_message` 전부 삭제 (`deleteByConversationId`).  
     - Redis `LRANGE ai:memory:unknown 0 -1`로 전체 조회.  
     - `USER:...` / `ASSISTANT:...` 파싱 후 `conversation_message`에 순서대로 INSERT (`sequence_index` 0, 1, 2, …).  
     - 해당 conversation의 `backed_up_at = now()` 로 UPDATE.

- **특징**  
  - unknown은 **매 스케줄마다 “전체 스냅샷”**으로 덮어쓴다. (이미 백업된 메시지 + 새로 쌓인 메시지를 매번 Redis 기준으로 통째로 다시 저장.)  
  - 따라서 “지금까지 백업한 개수”를 따로 추적하지 않아도 됨.

---

## 4. Repository / 서비스 변경

| 구분 | 내용 |
|------|------|
| **ConversationMessageRepository** | `deleteByConversationId(conversationId: Long): Mono<Void>` 추가. (unknown 전체 갱신 시 기존 메시지 삭제용.) |
| **ConversationService** | `ensureUnknownConversation(): Mono<Conversation>` 추가. (unknown용 1건 조회 또는 생성.) |
| **ConversationBackupScheduler** | 기존 “1일 경과 + backed_up_at IS NULL” 백업 뒤(또는 별도 블록으로) **unknown 백업** 단계 추가. |

- 기존 `conversation` / `conversation_message` 스키마는 그대로 사용.  
- `conversation`에 `(user_id, conversation_id) = ('unknown', 'unknown')` 한 건만 두고, 모든 state-less 메시지는 그 conversation의 `conversation_message`로만 저장.

---

## 5. 데이터 흐름 요약

```
[State-less 사용]
  POST /chat/state-less
    → Redis ai:memory:unknown 에 사용자/어시스턴트 메시지 append (현행 유지)

[매일 백업 스케줄]
  1) 기존: 1일 경과 + backed_up_at IS NULL 인 conversation → Redis → PSQL 백업
  2) unknown 분기:
     - LLEN ai:memory:unknown == 0 이면 skip
     - else:
       - ensureUnknownConversation() → conversation 1건 확보
       - deleteByConversationId(conv.id)
       - LRANGE ai:memory:unknown → conversation_message INSERT (sequence_index 순)
       - conversation.backed_up_at = now()
```

---

## 6. 체크리스트 (구현 순서)

1. **ConversationMessageRepository**에 `deleteByConversationId(conversationId: Long): Mono<Void>` 추가.
2. **ConversationService**에 `ensureUnknownConversation(): Mono<Conversation>` 구현.
3. **ConversationBackupScheduler**에 unknown 백업 분기 추가 (LLEN 확인 → ensure → delete 메시지 → LRANGE → INSERT → backed_up_at 갱신).
4. (선택) GET 대화 목록/메시지 조회 시 `userId=unknown` 인 경우도 동일 API로 조회 가능한지 확인. (이미 `user_id`로 조회하므로 `userId=unknown` 요청 시 unknown 대화도 반환되면 됨.)

---

## 7. 참고

- **Redis 키**: 계속 `ai:memory:unknown`만 사용. state-less API는 수정하지 않아도 됨 (저장만 하면 됨).
- **msgId 활용**: 필요 시 `GET /chat/support/conversations/unknown/messages?userId=unknown` 등으로 조회 시 `conversation_message.id`를 msgId로 내려주면 됨.
- **conversationId**: 클라이언트/API에서는 `userId=unknown`, `conversationId=unknown`으로 동일한 규칙 사용.
