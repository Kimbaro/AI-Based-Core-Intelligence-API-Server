package com.cantamony.aicoreintelligenceapi.controller.chat

import com.fasterxml.jackson.annotation.JsonAlias
import com.cantamony.aicoreintelligenceapi.service.chat.text.AiChatService
import com.cantamony.aicoreintelligenceapi.service.search.SearchCredentials
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import org.springframework.http.HttpStatus
import reactor.core.publisher.Flux

@RestController
@RequestMapping("/api/v1/chat")
class AiController(private val aiChatService: AiChatService) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 검색 API 자격증명 — **설계상 클라이언트가 입력해 요청 본문 `searchKeys`로 매 회 전달**한다(서버 영구 저장 없음).
     * `app.search.*` / 환경변수는 키가 본문에 없을 때만 폴백한다.
     */
    data class SearchKeysPayload(
        val googleApiKey: String? = null,
        val googleCx: String? = null,
        val naverClientId: String? = null,
        val naverClientSecret: String? = null,
        /** blog | news | webkr */
        val naverKind: String? = null,
        /** 카카오 REST API 키 — Daum 웹문서 검색 */
        @param:JsonAlias("kakao_rest_api_key")
        val kakaoRestApiKey: String? = null,
        /** Ollama Cloud Web Search API 키 (Bearer) */
        @param:JsonAlias("ollama_api_key")
        val ollamaApiKey: String? = null
    )

    data class LessChatRequest(
        val message: String,
        val temperature: Double? = null,
        /** true이면 SSE data 줄마다 JSON(phase/content/meta). false면 기존 순수 텍스트 델타. */
        val structuredStream: Boolean? = false,
        val searchKeys: SearchKeysPayload? = null
    )

    /** 사용자 구분용 고유 ID + 클라이언트가 관리하는 대화 ID. Redis 키: ai:memory:{userId}:{conversationId} */
    data class StateChatRequest(
        val userId: String,
        val conversationId: String,
        val message: String,
        val temperature: Double? = null,
        /** 이 메시지에 첨부된 이미지 S3 키 목록. 채팅 불러오기 시 대화 순서에 맞춰 표시됨 */
        val imageKeys: List<String>? = null,
        /** true이면 Snowii 단계·출처 메타가 포함된 JSON SSE */
        val structuredStream: Boolean? = false,
        val searchKeys: SearchKeysPayload? = null
    )

    // SSE: 대화 기억 없이 단발 응답
    @PostMapping(value = ["/state-less"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessageStream(
        @RequestBody request: LessChatRequest
    ): Flux<String> {
        log.debug("POST /chat/state-less message={}", request.message.take(100))
        logSearchKeysPresence("state-less", request.searchKeys)
        return aiChatService.chatStateless(
            conversationId = "",
            userMessage = request.message,
            temperature = request.temperature,
            structuredStream = request.structuredStream == true,
            searchCredentials = request.searchKeys.toSearchCredentials()
        )
    }

    /**
     * SSE(Interactive): 대화 기억 없이 단발 응답 + phase/meta JSON 이벤트를 강제한다.
     * 프론트에서 "의도 분석/검색/생성 중" 같은 상태 말풍선을 표시하기 위한 전용 엔드포인트.
     */
    @PostMapping(value = ["/state-less/interactive"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessageStreamInteractive(
        @RequestBody request: LessChatRequest
    ): Flux<String> {
        log.debug("POST /chat/state-less/interactive message={}", request.message.take(100))
        logSearchKeysPresence("state-less/interactive", request.searchKeys)
        return aiChatService.chatStateless(
            conversationId = "",
            userMessage = request.message,
            temperature = request.temperature,
            structuredStream = true,
            searchCredentials = request.searchKeys.toSearchCredentials()
        )
    }

    // SSE: conversationId별 대화를 Redis에 저장·조회. userId/conversationId 필수 (default 키 저장 방지)
    @PostMapping(value = ["/state"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendStatefulMessageStream(
        @RequestBody request: StateChatRequest
    ): Flux<String> {
        log.debug("POST /chat/state userId={} conversationId={} message={}", request.userId, request.conversationId, request.message.take(100))
        logSearchKeysPresence("state", request.searchKeys)
        if (request.userId.isBlank() || request.conversationId.isBlank()) {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "userId와 conversationId는 필수입니다. (default 키 저장 방지)"
            )
        }
        return aiChatService.chatStream(
            userId = request.userId,
            conversationId = request.conversationId,
            userMessage = request.message,
            temperature = request.temperature,
            imageKeys = request.imageKeys,
            structuredStream = request.structuredStream == true,
            searchCredentials = request.searchKeys.toSearchCredentials()
        )
    }

    /**
     * SSE(Interactive): 대화 기억(stateful) + phase/meta JSON 이벤트를 강제한다.
     * 상호대화 중 프론트 말풍선에 "의도 분석/웹 검색/RAG 생성 중" 등을 표시하기 위한 전용 엔드포인트.
     */
    @PostMapping(value = ["/state/interactive"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendStatefulMessageStreamInteractive(
        @RequestBody request: StateChatRequest
    ): Flux<String> {
        log.debug(
            "POST /chat/state/interactive userId={} conversationId={} message={}",
            request.userId,
            request.conversationId,
            request.message.take(100)
        )
        logSearchKeysPresence("state/interactive", request.searchKeys)
        if (request.userId.isBlank() || request.conversationId.isBlank()) {
            throw ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "userId와 conversationId는 필수입니다. (default 키 저장 방지)"
            )
        }
        return aiChatService.chatStream(
            userId = request.userId,
            conversationId = request.conversationId,
            userMessage = request.message,
            temperature = request.temperature,
            imageKeys = request.imageKeys,
            structuredStream = true,
            searchCredentials = request.searchKeys.toSearchCredentials()
        )
    }

    private fun SearchKeysPayload?.toSearchCredentials(): SearchCredentials {
        val p = this ?: return SearchCredentials.EMPTY
        return SearchCredentials(
            googleApiKey = p.googleApiKey,
            googleCx = p.googleCx,
            naverClientId = p.naverClientId,
            naverClientSecret = p.naverClientSecret,
            naverKind = p.naverKind,
            kakaoRestApiKey = p.kakaoRestApiKey,
            ollamaApiKey = p.ollamaApiKey
        )
    }

    /** 키 값은 로그에 남기지 않음 — 필드 존재 여부만 INFO로 남김(기본 로그 레벨에서도 확인 가능) */
    private fun logSearchKeysPresence(endpoint: String, keys: SearchKeysPayload?) {
        if (keys == null) {
            log.info("searchKeys [{}]: (absent — no searchKeys in JSON body)", endpoint)
            return
        }
        log.info(
            "searchKeys [{}]: googleKey={} googleCx={} naverId={} naverSecret={} naverKind={} kakaoKey={} ollamaKey={}",
            endpoint,
            !keys.googleApiKey.isNullOrBlank(),
            !keys.googleCx.isNullOrBlank(),
            !keys.naverClientId.isNullOrBlank(),
            !keys.naverClientSecret.isNullOrBlank(),
            keys.naverKind ?: "(default)",
            !keys.kakaoRestApiKey.isNullOrBlank(),
            !keys.ollamaApiKey.isNullOrBlank()
        )
    }
}