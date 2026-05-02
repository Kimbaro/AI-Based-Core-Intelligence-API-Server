package com.cantamony.aicoreintelligenceapi.controller.storage

import com.cantamony.aicoreintelligenceapi.service.storage.S3Service
import org.slf4j.LoggerFactory
import org.springframework.http.MediaType
import org.springframework.http.codec.multipart.FilePart
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.core.io.buffer.DataBufferUtils
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

/**
 * S3 호환 스토리지(MinIO) 이미지 업로드 API.
 * multipart/form-data로 "file" 파트를 받아 업로드하고, key와 Presigned URL을 반환한다.
 * Conversation 도메인 기준 저장 경로: userId, conversationId를 쿼리/폼으로 넘기면
 * S3 키가 {userId}/{conversationId}/{uuid}.{ext} 형태로 저장된다.
 */
@RestController
@RequestMapping("/api/v1/storage/images")
class ImageUploadController(private val s3Service: S3Service) {

    private val log = LoggerFactory.getLogger(javaClass)

    /** 비전 분석용 허용 이미지 형식만 (.ico 등 제외) */
    private val allowedImageTypes = setOf(
        "image/jpeg",
        "image/png",
        "image/gif",
        "image/webp"
    )

    /**
     * 이미지 업로드 (multipart/form-data, 파트명: file).
     * userId, conversationId를 넘기면 Conversation 기준 경로({userId}/{conversationId}/...)로 저장된다.
     * WebFlux에서는 MultipartFile 대신 FilePart를 사용한다.
     */
    @PostMapping(value = ["/upload"], consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun uploadImage(
        @RequestPart("file") filePart: FilePart,
        @RequestParam(required = false) userId: String?,
        @RequestParam(required = false) conversationId: String?
    ): Mono<S3Service.UploadResult> {
        log.debug("POST /storage/images/upload filename={} userId={} conversationId={}", filePart.filename(), userId, conversationId)
        val contentType = filePart.headers().contentType?.toString()?.lowercase()?.split(";")?.firstOrNull()?.trim() ?: ""
        if (contentType !in allowedImageTypes) {
            return Mono.error(ResponseStatusException(HttpStatus.BAD_REQUEST, "허용된 이미지 형식만 업로드할 수 있습니다. (JPEG, PNG, GIF, WebP. 현재: $contentType)"))
        }
        return DataBufferUtils.join(filePart.content())
            .map { dataBuffer ->
                val bytes = ByteArray(dataBuffer.readableByteCount())
                dataBuffer.read(bytes)
                DataBufferUtils.release(dataBuffer)
                bytes
            }
            .flatMap { bytes ->
                val uploadContentType = contentType.ifBlank { MediaType.APPLICATION_OCTET_STREAM_VALUE }
                s3Service.upload(
                    bytes = bytes,
                    contentType = uploadContentType,
                    originalFilename = filePart.filename(),
                    userId = userId,
                    conversationId = conversationId
                )
            }
            .onErrorResume { ex ->
                log.error("Image upload failed filename={}", filePart.filename(), ex)
                val msg = ex.message ?: ex.javaClass.simpleName
                Mono.error(ResponseStatusException(HttpStatus.BAD_GATEWAY, "이미지 저장 실패: $msg"))
            }
    }

    /**
     * S3 객체 키로 Presigned URL 조회. 채팅 불러오기 시 메시지의 imageKeys로 이미지 표시용.
     */
    @GetMapping("/presigned-url")
    fun getPresignedUrl(@RequestParam key: String): Mono<Map<String, String>> {
        return Mono.fromCallable {
            mapOf("key" to key, "url" to s3Service.createPresignedUrl(key))
        }.subscribeOn(Schedulers.boundedElastic())
    }
}
