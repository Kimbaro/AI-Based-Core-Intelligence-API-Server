package com.cantamony.aicoreintelligenceapi.controller.chat

import com.cantamony.aicoreintelligenceapi.service.image.ImageGenerationService
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono

/**
 * "이미지 생성" / "이미지 수정(img2img)" API.
 * - generate: 사용자 채팅 입력(한글 등) → 영어 프롬프트 변환 → x/flux2-klein:4b로 이미지 생성
 * - edit: 참조 이미지(S3 key) + 사용자 입력 → 영어 프롬프트 변환 → img2img
 */
@RestController
@RequestMapping("/chat")
class ImageGenerationController(private val imageGenerationService: ImageGenerationService) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class ImageGenerateRequest(
        /** 사용자가 요구한 이미지 설명 (한글 등). 이 내용을 영어 프롬프트로 변환 후 이미지 생성에 사용 */
        val prompt: String
    )

    data class ImageEditRequest(
        /** 수정 요구사항 (한글 등). 영어 프롬프트로 변환 후 참조 이미지와 함께 img2img에 사용 */
        val prompt: String,
        /** 참조 이미지 S3 키 (기존 업로드 API 반환값) */
        val imageKey: String
    )

    @PostMapping(
        value = ["/images/generate"],
        produces = [MediaType.IMAGE_PNG_VALUE],
        consumes = [MediaType.APPLICATION_JSON_VALUE]
    )
    fun generateImage(@RequestBody request: ImageGenerateRequest): Mono<ResponseEntity<ByteArray>> {
        val prompt = request.prompt?.trim() ?: ""
        if (prompt.isBlank()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "prompt는 필수이며 비어 있을 수 없습니다.")
        }
        log.debug("POST /chat/images/generate prompt={}", prompt.take(100))
        return imageGenerationService.generateFromUserPrompt(prompt)
            .map { bytes -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(bytes) }
            .onErrorResume { t ->
                log.warn("Image generation failed for prompt={}", prompt.take(80), t)
                Mono.error(ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Image generation failed: ${t.message}", t))
            }
    }

    @PostMapping(
        value = ["/images/edit"],
        produces = [MediaType.IMAGE_PNG_VALUE],
        consumes = [MediaType.APPLICATION_JSON_VALUE]
    )
    fun editImage(@RequestBody request: ImageEditRequest): Mono<ResponseEntity<ByteArray>> {
        val prompt = request.prompt?.trim() ?: ""
        val imageKey = request.imageKey?.trim() ?: ""
        if (prompt.isBlank()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "prompt는 필수이며 비어 있을 수 없습니다.")
        }
        if (imageKey.isBlank()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "imageKey는 필수이며 참조 이미지 1장이 필요합니다.")
        }
        log.debug("POST /chat/images/edit prompt={} imageKey={}", prompt.take(100), imageKey.take(80))
        return imageGenerationService.editFromUserPrompt(prompt, imageKey)
            .map { bytes -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(bytes) }
            .onErrorResume { t ->
                log.warn("Image edit failed for prompt={} imageKey={}", prompt.take(80), imageKey.take(50), t)
                Mono.error(ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Image edit failed: ${t.message}", t))
            }
    }
}
