# 회원 로그인 구상 (단순 아이디/패스워드·토큰 방식)

인증/보안 요소는 모두 제외하고, **아이디·패스워드·토큰** 세 가지로 사용자 계정을 구분하는 단순 로그인만 수용한다.  
당장의 서비스 오픈이 목적이며, 추후 JWT 등을 고려할 수 있다.

---

## 1. 현재 구조 요약

| 구분 | 내용 |
|------|------|
| API | 채팅/대화 API가 요청의 `userId`(문자열)를 그대로 사용. 인증 없음. |
| FE | 비로그인: UUID 생성. "토큰 로그인": UUID 입력 시 해당 값을 `userId`로 사용. |
| DB | `conversation.user_id` VARCHAR(255) 등만 존재. 회원 테이블 없음. |

---

## 2. 계정의 세 가지 요소

사용자 계정은 다음 세 가지로 구분한다.

| 요소 | 설명 |
|------|------|
| **아이디(login_id)** | 로그인 시 사용하는 식별자. 회원가입 시 사용자가 정함. |
| **패스워드(password)** | 아이디와 쌍으로 저장. 로그인 시 아이디+패스워드로 검증. |
| **토큰(token)** | UUID 형식. **계정 최초 생성(회원가입) 시 서버가 한 번 발급.** 이후 로그인 시 "토큰 로그인"으로 사용 가능. |

- 기존 사용자는 **아이디+패스워드** 로그인 또는 **토큰** 로그인 둘 다 가능.
- 토큰은 아이디/패스워드와 함께 계정 생성 시 한 번 발급되며, 클라이언트가 저장해 두고 쓰면 됨.

---

## 3. 회원 테이블 설계 (초안)

```sql
-- 회원 (아직 미적용, 구상용)
-- 계정 = 아이디 + 패스워드 + 토큰(UUID). 토큰은 최초 생성 시 발급.
CREATE TABLE member (
    id             BIGSERIAL PRIMARY KEY,
    login_id       VARCHAR(255) NOT NULL UNIQUE,
    password_hash  VARCHAR(255) NOT NULL,
    token          VARCHAR(36) NOT NULL UNIQUE,
    display_name   VARCHAR(100) NULL,
    created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX idx_member_login_id ON member(login_id);
CREATE UNIQUE INDEX idx_member_token ON member(token);
```

- **token**: UUID 문자열(36자). `conversation.user_id`에 그대로 넣어도 되므로, **API·FE에서 사용하는 userId = token**으로 통일하면 기존 채팅 API 스키마 변경 없이 사용 가능.
- **password_hash**: 단순 해시 저장(예: BCrypt). 보안 강화는 추후 단계에서.

---

## 4. 로그인 방식

| 방식 | 입력 | 동작 |
|------|------|------|
| **아이디/패스워드** | `login_id` + `password` | DB에서 해당 회원 조회 후 비밀번호 검증 → 성공 시 해당 계정의 `token` 반환. |
| **토큰** | `token` (UUID) | DB에서 해당 token 조회 → 있으면 해당 계정으로 로그인 처리, `token`(= userId) 반환. |

- 둘 다 성공 시 응답에 **userId(= token)** 를 내려주면, 클라이언트는 기존처럼 `chatStore.userId = token`으로 두고 모든 채팅 API에 `userId`로 전달하면 됨.

---

## 5. API 엔드포인트 구상

| 메서드 | 경로 | 설명 |
|--------|------|------|
| POST | `/auth/register` | 회원가입: `login_id`, `password` 등 입력. 서버가 **token(UUID)** 생성해 DB에 저장 후, 생성된 **token**을 응답에 포함해 반환. (최초 1회 발급) |
| POST | `/auth/login` | 로그인: 요청 본문이 **`login_id` + `password`** 이거나 **`token`** 둘 중 하나. 검증 성공 시 해당 계정의 **token**(= userId) 반환. |

- **GET /auth/me** 등은 선택. 필요 시 `token`을 쿼리/헤더로 받아 회원 정보만 반환하도록 추가 가능.
- 세션·쿠키·JWT·리프레시·로그아웃 전용 API는 현재 구상에서 제외. 로그아웃은 클라이언트에서 토큰만 버리면 됨.

---

## 6. 기존 채팅 API와의 연결

- `conversation.user_id`는 그대로 VARCHAR(255) 사용.
- 로그인한 사용자: **userId = member.token** (UUID 문자열)을 사용.
- 비로그인: 기존처럼 anonymous UUID 또는 `unknown` 등 클라이언트가 넘기는 값 그대로 사용.
- 별도 인증 필터 없이, 요청에 들어온 `userId`를 그대로 신뢰하는 구조를 유지해도 됨. (추후 JWT 도입 시, 검증 후 userId를 토큰에서 채우는 식으로 확장 가능.)

---

## 7. 프론트엔드 연동 구상

- **회원가입**: `login_id`, `password` 전송 → 서버가 token(UUID) 생성 후 응답. **토큰은 최초 1회만 내려오므로** 사용자에게 저장 안내(복사 등).
- **로그인**:  
  - **아이디/패스워드**: `login_id`, `password` 전송 → 응답의 `userId`(token)를 `chatStore.userId`에 설정.  
  - **토큰**: `token` 전송 → 동일하게 `userId`(token) 수신 후 `chatStore.userId` 설정.
- **API 요청**: 기존과 동일. 로그인 사용자는 `chatStore.userId`(= token)를 그대로 채팅/대화 API의 `userId`로 전달.
- 세션·쿠키·Authorization 헤더는 현재 단계에서 필수 아님. (추후 JWT 도입 시 헤더에 토큰 넣는 방식으로 확장 가능.)

---

## 8. 적용 순서 제안

1. **DB**: `member` 테이블 생성. `token`은 INSERT 시 `UUID 랜덤 생성` 후 저장.
2. **API**:  
   - `POST /auth/register`: login_id, password 수신 → password_hash 저장, token(UUID) 생성 후 저장 → 응답에 token 반환.  
   - `POST /auth/login`: (login_id + password) 또는 (token) 수신 → 검증 후 해당 계정의 token 반환.
3. **FE**: 회원가입 폼(아이디, 패스워드) / 로그인 폼(아이디+패스워드 또는 토큰) → 응답의 userId(token)로 `chatStore.userId` 설정.

---

## 9. 추후 고려 (현재 범위 아님)

- **JWT**: 서비스 안정화 후, 토큰 대신 또는 토큰과 함께 JWT 도입 검토.
- **보안 강화**: HTTPS, 비밀번호 정책, 토큰 재발급, 로그아웃 시 토큰 무효화 등은 필요 시 단계적으로 추가.
