# 연동 API v2 명세

외부 연동·브라우저 등에서 호출하는 **HTTP GET 전용** API입니다. 기본 URL은 배포 환경에 따라 `{origin}/api/v2` 입니다.

**구현 클래스:** `com.cantamony.aicoreintelligenceapi.controller.integration.IntegrationV2Controller`

---

## 공통

| 항목 | 내용 |
|------|------|
| Base path | `/api/v2` |
| 메서드 | **GET** (쿼리스트링) |
| 문자 인코딩 | UTF-8 (`message`, `prompt` 등은 URL 인코딩 권장) |
| 쿼리 길이 | `message` / `prompt` 는 설정 상한 이하 (기본 **4096**자, `app.integration.v2.max-query-chars`) |
| 응답 캐시 | `Cache-Control: no-store` (`IntegrationV2CacheControlWebFilter`) |
| 인증 | `app.integration.v2.require-member-token`(기본 **true**)일 때 모든 v2 URL에 **`token` 쿼리**가 필요합니다. 값은 DB `member.token`(회원가입·로그인 응답의 UUID)과 **완전 일치**해야 합니다. 없거나 불일치 시 **401** JSON(`code`: `TOKEN_REQUIRED` / `TOKEN_INVALID`). 로컬만 검증 끄기: `require-member-token: false`. |
| 검색 키 | v2는 **요청 본문에 `searchKeys` 없음**. 날짜 검색 등 웹 검색은 **네이버·카카오 API만** 호출한다(Google·올라마 클라우드·위키 미사용). `app.integration.v2.search-keys`의 네이버·카카오 값을 쓰고, 비어 있으면 `app.search.*` 폴백. **v1** POST는 기존처럼 프론트 `searchKeys` 유지·전 엔진 병합(`searchAll`). |

### 설정 (`application.yml`)

```yaml
app:
  integration:
    v2:
      max-query-chars: 4096
      require-member-token: true
      zone-id: Asia/Seoul   # 날짜 검색 LLM 컨텍스트용
      search-keys:
        naver-client-id: ${INTEGRATION_V2_NAVER_CLIENT_ID:}
        naver-client-secret: ${INTEGRATION_V2_NAVER_CLIENT_SECRET:}
        kakao-rest-api-key: ${INTEGRATION_V2_KAKAO_REST_API_KEY:}
        ollama-api-key: ${INTEGRATION_V2_OLLAMA_API_KEY:}
```

### CORS

- **`/api/v2/**`**: 모든 Origin 허용 (`Access-Control-Allow-Origin` 와일드카드), **`credentials` 불가** (브라우저 스펙).
- **`/api/v1/**` 등 그 외**: 기존 도메인 화이트리스트 + `credentials` 가능.

브라우저에서 임의 도메인 → `https://api.cantamony.com/api/v2/...` 호출 시 CORS는 v2 규칙으로 통과합니다. **쿠키 기반 인증**이 필요하면 Origin 고정 방식으로 별도 검토가 필요합니다.

---

## 1. 무상태 채팅 (SSE)

스트리밍 응답. 토큰 단위로 `data:` 라인이 반복됩니다.

| 항목 | 값 |
|------|-----|
| **URL** | `GET /api/v2/chat/state-less` |
| **Query** | `message` (필수), `temperature` (선택, number) |
| **성공** | `200`, `Content-Type: text/event-stream` |
| **실패** | `400` — 빈 `message` 또는 길이 초과 |

동작은 내부적으로 게스트 무상태 채팅과 동일하며, **웹 검색·structuredStream 미사용**.

---

## 2. 무상태 채팅 (완료 문장, JSON)

SSE 없이 한 번에 본문만 받을 때 사용합니다.

| 항목 | 값 |
|------|-----|
| **URL** | `GET /api/v2/chat/state-less/complete` |
| **Query** | `message` (필수), `temperature` (선택) |
| **성공** | `200`, `Content-Type: application/json` |

**응답 본문 예시**

```json
{
  "content": "모델이 생성한 전체 텍스트"
}
```

---

## 3. 이미지 생성 (S3 Presigned URL)

텍스트 프롬프트로 이미지를 생성한 뒤 S3에 저장하고, **조회용 URL만** 반환합니다.

| 항목 | 값 |
|------|-----|
| **URL** | `GET /api/v2/images/generate` |
| **Query** | `prompt` (필수), `width` (선택), `height` (선택) |
| **성공** | `200`, `Content-Type: application/json` |
| **실패** | `400` — 검증 실패, `502` — 생성·업로드 실패 |

**크기 규칙** (`ImageGenerationService.resolveImageDimensions`)

- 둘 다 생략: 기본 **460×460** (정사각형).
- 하나만 지정: **정사각형**으로 해당 변 길이.
- 둘 다 지정: 해당 가로·세로 (각각 **256~2048** 클램프).

**응답 본문 예시**

```json
{
  "url": "https://..."
}
```

`url` 은 S3 객체에 대한 **Presigned GET URL**이며, 만료는 `s3.presigned-expiration-minutes` 설정을 따릅니다.

---

## 4. 메시지 → 이모지 1개

| 항목 | 값 |
|------|-----|
| **URL** | `GET /api/v2/chat/emoji` |
| **Query** | `message` (필수) |
| **성공** | `200`, `application/json` |

**응답 본문 예시**

```json
{
  "emoji": "🔥"
}
```

LLM 실패 시 서버에서 대체 이모지로 폴백할 수 있습니다.

---

## 5. 날짜·내용 검색 (요약 + 출처)

자연어에 **하루가 특정되는 날짜**가 있으면 웹검색 후 요약하고, 없으면 422로 거절합니다. **연월일**은 `2026-04-06`, `2026/4/6`, `2026년 4월 6일` 등, **상대**는 `그제`·`어제`·`오늘`·`내일`·`모레` 등(Asia/Seoul 기준)을 입력할 수 있습니다. `오늘` 등은 서버에서 규칙으로도 해석하므로 LLM이 날짜를 빠뜨려도 동작합니다. 응답의 `normalizedDate`는 항상 `YYYY-MM-DD`입니다.

| 항목 | 값 |
|------|-----|
| **URL** | `GET /api/v2/search/dated` |
| **Query** | `message` (필수) |
| **성공** | `200`, `application/json` |
| **날짜 불가** | `422`, `application/json` (`success: false`, `code: DATE_REQUIRED`) |
| **기타** | `400`, 검색·요약 실패 시 `502` 등 |

**성공 응답 예시**

```json
{
  "success": true,
  "normalizedDate": "2026-04-06",
  "searchQuery": "실제로 검색에 사용한 쿼리 문자열",
  "summary": "검색 결과를 한국어 불릿 등으로 요약한 텍스트",
  "analysis": "스니펫·(가능하면) 페이지에서 추출한 본문 발췌를 근거로 한 서술형 안내 메시지",
  "contentMessage": "summary와 analysis를 구분선으로 이어 붙인 단일 문자열(한 화면 표시용)",
  "sources": [
    {
      "title": "제목",
      "url": "https://...",
      "source": "GOOGLE",
      "snippet": "스니펫 (선택)"
    }
  ]
}
```

**실패 응답 예시 (날짜 없음)** — `422`, `message`는 LLM이 생성한 상세 안내이거나, 실패·파싱 오류 시 서버 기본 안내(날짜가 왜 필요한지, 인식되는 표현 예·비예, 재요청 예시 포함)로 채워집니다.

```json
{
  "success": false,
  "code": "DATE_REQUIRED",
  "message": "(여러 문단의 한국어 설명 — API가 하루 단위 날짜가 필요한 이유, 가능한 표현 예, 모호한 표현 예, 다시 보낼 때 메시지 예시 등)"
}
```

내부 동작: 현재 시각(`app.integration.v2.zone-id`)을 LLM에 주입 → 날짜 게이트 → `SearchService.searchNaverAndKakaoOnly`(네이버·카카오 각각 **기본 2건** API 조회, Google·올라마·위키 미사용) → `dated-search.max-articles`개까지 URL에 HTTP GET으로 **본문 추출** → `SnowiiRagComposer.summarizeSearchResults`(불릿)와 `analyzeDatedSearch`(사용자 안내용 서술) **병렬** → 응답에 `contentMessage`로 둘을 합친 문자열 포함.

설정(`app.integration.v2.dated-search`): `per-engine-results`(엔진당 건수, 기본 2), `fetch-article-bodies`(기본 true), `max-articles`(본문 GET 상한, 기본 4), `max-chars-per-article`, `fetch-timeout-seconds`, `max-concurrency`. 본문 추출이 실패하면 해당 링크는 스니펫만 씁니다. 페이월·봇 차단·느린 사이트는 빈 본문으로 넘어갈 수 있습니다. 내부·메타데이터 URL 등은 요청하지 않도록 **호스트 수준**으로 제한합니다.

---

## 엔드포인트 요약

| 메서드 | 경로 | 응답 타입 |
|--------|------|-----------|
| GET | `/api/v2/chat/state-less` | SSE |
| GET | `/api/v2/chat/state-less/complete` | JSON `{ content }` |
| GET | `/api/v2/images/generate` | JSON `{ url }` |
| GET | `/api/v2/chat/emoji` | JSON `{ emoji }` |
| GET | `/api/v2/search/dated` | JSON (성공/422 본문 구조 상이) |

---

## 브라우저에서 GET 호출

운영 API 호스트 예: `https://api.cantamony.com` (로컬이면 `http://localhost:9000` 등으로 바꿈).

### 주소창에 붙여 넣기 (가장 단순)

- **한글·공백·특수문자**가 들어가면 반드시 **퍼센트 인코딩**된 URL을 써야 합니다. (브라우저가 주소 입력 시 자동 인코딩해 주는 경우도 있으나, 복사·공유 시에는 인코딩된 문자열이 안전합니다.)
- **URL 전체 길이**는 브라우저·서버 제한(대략 2KB~8KB대)이 있어, 긴 `message`/`prompt`는 **주소창 대신 스크립트**에서 `fetch` + `URLSearchParams` 사용을 권장합니다.
- **SSE**(`…/chat/state-less`)는 주소창으로 열면 **원시 스트림 텍스트**가 보입니다. 화면에 스트리밍으로 붙이려면 **JavaScript `fetch` + `ReadableStream`** 또는 `EventSource`(GET·SSE 규격에 맞을 때)로 처리합니다.

### URL 패턴 (쿼리만 조합)

아래에서 `{ORIGIN}` 은 `https://api.cantamony.com` 처럼 **스킴+호스트**(포트 포함)까지입니다.

```
{ORIGIN}/api/v2/chat/state-less?token={회원토큰}&message={메시지}&temperature={숫자}
{ORIGIN}/api/v2/chat/state-less/complete?token={회원토큰}&message={메시지}&temperature={숫자}
{ORIGIN}/api/v2/images/generate?token={회원토큰}&prompt={프롬프트}&width={숫자}&height={숫자}
{ORIGIN}/api/v2/chat/emoji?token={회원토큰}&message={메시지}
{ORIGIN}/api/v2/search/dated?token={회원토큰}&message={메시지}
```

`token`은 `require-member-token: true`일 때 필수. `temperature`·`width`·`height` 는 생략 가능(명세의 기본값 규칙 적용).

### 영문만 — 주소창에 그대로 복사 가능한 예시

```
https://api.cantamony.com/api/v2/chat/state-less/complete?token=63151794-61ba-4175-9bd2-64c13241fd61&message=Hello&temperature=0.3

https://api.cantamony.com/api/v2/images/generate?token=63151794-61ba-4175-9bd2-64c13241fd61&prompt=sunset%20ocean&width=768&height=432

https://api.cantamony.com/api/v2/chat/emoji?token=63151794-61ba-4175-9bd2-64c13241fd61&message=great

https://api.cantamony.com/api/v2/search/dated?token=63151794-61ba-4175-9bd2-64c13241fd61&message=2026-04-06%20korea%20news
```

### JavaScript에서 안전하게 조합 (한글·긴 문장)

```javascript
const ORIGIN = 'https://api.cantamony.com';
const params = new URLSearchParams({ message: '안녕하세요', temperature: '0.3' });
const url = `${ORIGIN}/api/v2/chat/state-less/complete?${params.toString()}`;
// 새 탭에서 열기
window.open(url, '_blank');
// 또는 JSON 받기
fetch(url).then(r => r.json()).then(console.log);
```

SSE 스트림을 읽는 예(요약):

```javascript
const u = new URL('/api/v2/chat/state-less', 'https://api.cantamony.com');
u.searchParams.set('message', 'Hello');
const res = await fetch(u);
const reader = res.body.getReader();
const dec = new TextDecoder();
for (;;) {
  const { value, done } = await reader.read();
  if (done) break;
  console.log(dec.decode(value));
}
```

### 크로스 오리진 (다른 사이트에서 `fetch`)

`/api/v2` 는 CORS상 **임의 Origin**에서 호출 가능합니다. 다만 **`credentials: 'include'`(쿠키 전송)** 는 스펙상 와일드카드 Origin과 함께 쓸 수 없으므로, 쿠키 연동이 필요하면 별도 정책이 필요합니다.

---

## v1과의 관계

- 앱·기존 클라이언트용 API는 **`/api/v1/...`** 를 사용합니다.
- 연동 전용 **`/api/v2/...`** 는 GET 중심·위 명세와 별도로 진화할 수 있습니다.
