package com.cantamony.aicoreintelligenceapi.controller.integration

import com.cantamony.aicoreintelligenceapi.config.IntegrationV2Properties
import com.cantamony.aicoreintelligenceapi.service.chat.text.AiChatService
import com.cantamony.aicoreintelligenceapi.service.image.ImageGenerationService
import com.cantamony.aicoreintelligenceapi.service.image.ImageGenerationService.Companion.resolveImageDimensions
import com.cantamony.aicoreintelligenceapi.service.integration.DatedSearchIntegrationService
import com.cantamony.aicoreintelligenceapi.service.integration.DatedSearchResponseDto
import com.cantamony.aicoreintelligenceapi.service.integration.IntegrationEmojiService
import com.cantamony.aicoreintelligenceapi.service.storage.S3Service
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

@RestController
@RequestMapping("/api/v2")
class IntegrationV2Controller(
    private val aiChatService: AiChatService,
    private val imageGenerationService: ImageGenerationService,
    private val s3Service: S3Service,
    private val integrationEmojiService: IntegrationEmojiService,
    private val datedSearchIntegrationService: DatedSearchIntegrationService,
    private val integrationV2Properties: IntegrationV2Properties
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @GetMapping(value = ["/chat/state-less"], produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun stateLess(
        @RequestParam message: String,
        @RequestParam(required = false) temperature: Double?
    ): Flux<String> {
        val m = validateQueryParam("message", message)
        return aiChatService.chatStateless(
            conversationId = "",
            userMessage = m,
            temperature = temperature,
            structuredStream = false,
            searchCredentials = integrationV2Properties.searchCredentialsForV2()
        )
    }

    /**
     * 무상태 채팅 — SSE 없이 완성된 답변만 JSON 한 번에 반환 (`data:` 프레임 없음).
     */
    @GetMapping(value = ["/chat/state-less/complete"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun stateLessComplete(
        @RequestParam message: String,
        @RequestParam(required = false) temperature: Double?
    ): Mono<StatelessChatCompleteBody> {
        val m = validateQueryParam("message", message)
        return aiChatService.chatStateless(
            conversationId = "",
            userMessage = m,
            temperature = temperature,
            structuredStream = false,
            searchCredentials = integrationV2Properties.searchCredentialsForV2()
        )
            .collectList()
            .map { chunks -> StatelessChatCompleteBody(content = chunks.joinToString("")) }
    }

    @GetMapping(value = ["/images/generate"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun generateImage(
        @RequestParam prompt: String,
        @RequestParam(required = false) width: Int?,
        @RequestParam(required = false) height: Int?
    ): Mono<IntegrationImageS3UrlBody> {
        val p = validateQueryParam("prompt", prompt)
        val (w, h) = resolveImageDimensions(width, height)
        return imageGenerationService.generateFromUserPrompt(p, w, h)
            .flatMap { bytes ->
                s3Service.upload(
                    bytes = bytes,
                    contentType = MediaType.IMAGE_PNG_VALUE,
                    originalFilename = "generated.png",
                    userId = null,
                    conversationId = null
                )
            }
            .map { ur ->
                IntegrationImageS3UrlBody(url = ur.presignedUrl)
            }
            .onErrorMap { t ->
                log.warn("Integration v2 image generate failed", t)
                ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "이미지 생성 또는 저장에 실패했습니다: ${t.message ?: t.javaClass.simpleName}"
                )
            }
    }

    @GetMapping(value = ["/chat/emoji"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun emoji(@RequestParam message: String): Mono<IntegrationEmojiBody> {
        val m = validateQueryParam("message", message)
        return integrationEmojiService.pickSingleEmoji(m).map { IntegrationEmojiBody(emoji = it) }
    }

    @GetMapping(value = ["/search/dated"], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun searchDated(@RequestParam message: String): Mono<ResponseEntity<DatedSearchResponseDto>> {
        val m = validateQueryParam("message", message)
        return datedSearchIntegrationService.search(m).map { body ->
            if (body.success) {
                ResponseEntity.ok(body)
            } else {
                ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(body)
            }
        }
    }

    private fun validateQueryParam(name: String, value: String): String {
        val t = value.trim()
        if (t.isEmpty()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "${name}은(는) 필수이며 비어 있을 수 없습니다.")
        }
        val max = integrationV2Properties.maxQueryChars
        if (t.length > max) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "${name} 길이는 최대 $max 자까지 허용됩니다.")
        }
        return t
    }
}

/** S3 업로드 후 조회 가능한 Presigned GET URL만 반환 */
data class IntegrationImageS3UrlBody(
    val url: String
)

data class IntegrationEmojiBody(
    val emoji: String
)

data class StatelessChatCompleteBody(
    val content: String
)
