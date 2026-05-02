# 다음 계획: 이미지 생성 기능 연동

백엔드 이미지 생성 API(`POST /api/v1/chat/images/generate`)는 구현 완료.  
프론트엔드에서 "이미지 생성" 모드를 선택했을 때 이 API를 호출하고, 생성된 이미지를 채팅에 표시하는 연동이 필요함.

---

## 1. 현재 상태

| 구분 | 상태 |
|------|------|
| **백엔드** | ✅ 한글→영어 프롬프트 변환(gemma4:e2b) + 이미지 생성(x/z-image-turbo:latest) API 구현 완료 |
| **프론트** | ✅ 서비스 타입 선택 UI 있음 (`텍스트/이미지`, `이미지 생성`, `문서 생성`) |
| **미연동** | `이미지 생성` 선택 시에도 기존 채팅(chatState/chatStateless)으로만 전송됨 |

---

## 2. 다음 작업 계획

### Phase A: API·클라이언트

1. **이미지 생성 API 클라이언트 추가** (`ai-fe-server/src/api/modules/chat.js`)
   - `generateImage(prompt)` 함수 추가.
   - `POST chat/images/generate`, body: `{ prompt }`, 응답은 **이미지 바이너리(blob)**.
   - `api/client.js`에 `requestBlob(path, body)` 또는 기존 `request` 확장으로 `responseType: 'blob'` 처리하여 `Blob` 반환.

2. **공통 클라이언트 보강** (`ai-fe-server/src/api/client.js`)
   - 이미지처럼 JSON이 아닌 바이너리 응답을 받을 수 있도록:
     - 예: `requestBlob(path, options)` → `fetch` 후 `res.blob()` 반환.
   - 또는 `post(path, body, { responseType: 'blob' })` 형태로 옵션 지원.

### Phase B: 전송 분기 및 메시지 형태

3. **`sendMessage` 분기** (`ai-fe-server/src/views/HomePage.vue`)
   - 실제 사용 서비스 타입이 `이미지 생성`일 때(`effectiveServiceType === 'image-gen'`):
     - 기존 채팅 API(chatStateless/chatState) 호출하지 않음.
     - **텍스트만** 전송 허용(이미지 첨부는 이미지 생성 모드에서는 무시하거나 툴팁으로 안내).
   - 순서:
     - 사용자 말풍선 추가: `addUserBubble()` (이미지 URL은 비움 또는 무시).
     - AI 말풍선 추가: `addAiBubble('')` + 로딩 문구(예: "이미지 생성 중…").
     - `generateImage(userMessage)` 호출 → 응답 `Blob` 수신.
     - 해당 AI 메시지에 `imageUrls: [URL.createObjectURL(blob)]` 설정, `text`는 빈 문자열 또는 짧은 캡션, `elapsed` 설정 후 `messages = [...messages]`로 반응성 유지.
   - 에러 시: 기존과 동일하게 `apiError` 설정, AI 말풍선에 오류 메시지 표시.

4. **메시지 구조**
   - AI 메시지는 이미 `imageUrls`를 지원함(채팅 영역 하단 `msg.imageUrls` 렌더링).
   - 이미지 생성 결과는 `role: 'ai'`, `text: ''`(또는 캡션), `imageUrls: [blobUrl]` 로 동일 구조 사용 가능.
   - 필요 시 "생성된 이미지" 등 짧은 `text` 추가.

### Phase C: UX·제한

5. **이미지 생성 모드 UX**
   - 이미지 생성 모드일 때:
     - **입력**: 텍스트만 사용(한글 요청 → 백엔드에서 영어 프롬프트로 변환).
     - **첨부 버튼**: 비활성화하거나, 클릭 시 "이미지 생성 모드에서는 텍스트만 입력해 주세요" 툴팁/토스트 표시.
   - 로딩 중 문구: "이미지 생성 중…" 등으로 `isTyping` 또는 ai 말풍선 `text`에 표시.

6. **Blob URL 해제**
   - 생성된 이미지를 `URL.createObjectURL(blob)`로 표시할 경우, 대화 목록에서 제거되거나 페이지 이탈 시 `URL.revokeObjectURL(blobUrl)` 호출하여 메모리 누수 방지.
   - 기존 `pendingImageUploads`의 `revokeObjectURL` 처리와 유사하게, 이미지 생성으로 추가된 AI 메시지의 `imageUrls`에 대한 revoke를 `onUnmounted` 또는 메시지 삭제 시 수행.

### Phase D: (선택) 문서 생성

7. **문서 생성 모드**
   - 현재는 `document-gen` 라벨만 있고 동작 없음. 별도 스펙 확정 후 백엔드 API·프론트 분기 추가.

---

## 3. 작업 순서 제안

| 순서 | 작업 | 산출물 |
|------|------|--------|
| 1 | `client.js`에 `requestBlob`(또는 blob 응답 지원) 추가 | `api/client.js` |
| 2 | `chat.js`에 `generateImage(prompt)` 추가 | `api/modules/chat.js` |
| 3 | `HomePage.vue`의 `sendMessage`에서 `image-gen` 분기 및 generateImage 호출 | `views/HomePage.vue` |
| 4 | 이미지 생성 모드에서 첨부 비활성/안내, 로딩 문구, blob URL revoke | `HomePage.vue` |

---

## 4. 테스트 체크리스트

- [ ] Ollama에 `x/z-image-turbo:latest` 모델 풀 및 로컬에서 `ollama run x/z-image-turbo:latest "a cat"` 로 이미지 생성 확인.
- [ ] 백엔드 단독: `POST /api/v1/chat/images/generate` with `{ "prompt": "귀여운 고양이" }` → 200 + PNG body.
- [ ] 프론트: 서비스 타입 "이미지 생성" 선택 후 한글 입력 전송 → 생성 이미지가 AI 말풍선에 표시.
- [ ] 에러 시(모델 미로드, 타임아웃 등): 500 등 적절한 메시지/에러 표시.

---

## 5. 참고

- 백엔드 이미지 생성: `ImageGenerationController`, `ImageGenerationService`, `OllamaOptionsFactory.MODEL_IMAGE_GEN`, `DEFAULT_IMAGE_WIDTH`.
- 프론트 서비스 타입: `selectedAiServiceType`, `effectiveServiceType`(비로그인 시 `text-image` 강제).
