package com.cantamony.aicoreintelligenceapi.controller.chat

import com.cantamony.aicoreintelligenceapi.service.image.ImageGenerationService
import com.cantamony.aicoreintelligenceapi.service.image.ImageGenerationService.Companion.resolveImageDimensions
import com.cantamony.aicoreintelligenceapi.service.image.ImageGenerationJobService
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono

/**
 * "이미지 생성" / "이미지 수정(img2img)" API.
 * - generate: 사용자 채팅 입력(한글 등) → 영어 프롬프트 변환 → x/z-image-turbo:latest로 이미지 생성
 * - edit: 참조 이미지(S3 key) + 사용자 입력 → 영어 프롬프트 변환 → img2img
 */
@RestController
@RequestMapping("/api/v1/chat")
class ImageGenerationController(
    private val imageGenerationService: ImageGenerationService,
    private val imageGenerationJobService: ImageGenerationJobService
) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class ImageGenerateRequest(
        /** 사용자가 요구한 이미지 설명 (한글 등). 이 내용을 영어 프롬프트로 변환 후 이미지 생성에 사용 */
        val prompt: String,
        /** 생성 너비(px). 없으면 서버 기본. */
        val width: Int? = null,
        /** 생성 높이(px). 없으면 [width]와 같게 하여 정사각형. 둘 다 없으면 기본 정사각형. */
        val height: Int? = null
    )

    data class ImageJobCreatedResponse(val jobId: String)

    data class ImageEditRequest(
        /** 수정 요구사항 (한글 등). 영어 프롬프트로 변환 후 참조 이미지와 함께 img2img에 사용 */
        val prompt: String,
        /** 참조 이미지 S3 키 (기존 업로드 API 반환값) */
        val imageKey: String,
        /** 출력 너비(px). [height]와 모두 생략 시 참조 이미지 비율을 유지하고 긴 변을 460px로 맞춤. */
        val width: Int? = null,
        /** 출력 높이(px). 둘 다 생략 시 참조 비율 + 460p 긴 변 기준. */
        val height: Int? = null
    )

    @PostMapping(
        value = ["/images/generate"],
        produces = [MediaType.APPLICATION_JSON_VALUE],
        consumes = [MediaType.APPLICATION_JSON_VALUE]
    )
    fun generateImage(@RequestBody request: ImageGenerateRequest): Mono<ResponseEntity<ImageJobCreatedResponse>> {
        val prompt = request.prompt?.trim() ?: ""
        if (prompt.isBlank()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "prompt는 필수이며 비어 있을 수 없습니다.")
        }
        val (w, h) = resolveImageDimensions(request.width, request.height)
        log.debug("POST /chat/images/generate prompt={} width={} height={}", prompt.take(100), w, h)
        return imageGenerationJobService.enqueueGenerate(prompt, w, h)
            .map { created ->
                ResponseEntity.status(HttpStatus.ACCEPTED)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(ImageJobCreatedResponse(created.jobId))
            }
    }

    @GetMapping(
        value = ["/images/jobs/{jobId}"],
        produces = [MediaType.APPLICATION_JSON_VALUE]
    )
    fun getJob(@PathVariable jobId: String): Mono<ResponseEntity<ImageGenerationJobService.ImageJob>> =
        imageGenerationJobService.getJob(jobId)
            .map { ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(it) }
            .onErrorResume { t ->
                Mono.error(ResponseStatusException(HttpStatus.NOT_FOUND, "job not found: ${t.message}", t))
            }

    @GetMapping(
        value = ["/images/jobs/{jobId}/result"],
        produces = [MediaType.IMAGE_PNG_VALUE]
    )
    fun getJobResultPng(@PathVariable jobId: String): Mono<ResponseEntity<ByteArray>> =
        imageGenerationJobService.getResultPng(jobId)
            .map { bytes -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(bytes) }
            .onErrorResume { t ->
                val msg = t.message ?: t.javaClass.simpleName
                val status = when {
                    msg.contains("not finished", ignoreCase = true) -> HttpStatus.ACCEPTED
                    msg.contains("job not found", ignoreCase = true) -> HttpStatus.NOT_FOUND
                    else -> HttpStatus.BAD_REQUEST
                }
                Mono.error(ResponseStatusException(status, msg, t))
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
        log.debug(
            "POST /chat/images/edit prompt={} imageKey={} width={} height={}",
            prompt.take(100),
            imageKey.take(80),
            request.width,
            request.height
        )
        return imageGenerationService.editFromUserPrompt(prompt, imageKey, request.width, request.height)
            .map { bytes -> ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).body(bytes) }
            .onErrorResume { t ->
                log.warn("Image edit failed for prompt={} imageKey={}", prompt.take(80), imageKey.take(50), t)
                Mono.error(ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Image edit failed: ${t.message}", t))
            }
    }
}
