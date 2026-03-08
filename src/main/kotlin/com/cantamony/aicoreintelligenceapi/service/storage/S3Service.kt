package com.cantamony.aicoreintelligenceapi.service.storage

import com.cantamony.aicoreintelligenceapi.config.S3Properties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import software.amazon.awssdk.core.sync.RequestBody
import software.amazon.awssdk.services.s3.S3Client
import software.amazon.awssdk.services.s3.model.PutObjectRequest
import software.amazon.awssdk.services.s3.presigner.S3Presigner
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest
import software.amazon.awssdk.core.ResponseBytes
import software.amazon.awssdk.core.sync.ResponseTransformer
import software.amazon.awssdk.services.s3.model.GetObjectRequest
import software.amazon.awssdk.services.s3.model.GetObjectResponse
import java.time.Duration
import java.util.UUID

/**
 * S3 호환 스토리지(MinIO / AWS S3) 이미지 업로드 및 Presigned URL 생성.
 * Conversation 도메인(userId, conversationId)을 경로에 반영: {userId}/{conversationId}/{uuid}.{ext}
 * 파일명은 UUID + 원본 확장자로 저장하여 중복을 방지한다.
 */
@Service
class S3Service(
    private val s3Client: S3Client,
    private val s3Presigner: S3Presigner,
    private val s3Properties: S3Properties
) {
    private val log = LoggerFactory.getLogger(javaClass)

    data class UploadResult(
        val key: String,
        val presignedUrl: String,
        val contentType: String
    )

    /**
     * 바이트 배열을 지정한 키/Content-Type으로 업로드하고 Presigned URL을 반환한다.
     * userId, conversationId가 둘 다 있으면 경로를 {userId}/{conversationId}/{uuid}.{ext} 로 저장한다.
     * 키는 UUID + 확장자 형식으로 생성하여 중복을 방지한다.
     */
    fun upload(
        bytes: ByteArray,
        contentType: String,
        originalFilename: String?,
        userId: String? = null,
        conversationId: String? = null
    ): Mono<UploadResult> = Mono.fromCallable {
        val key = buildKey(originalFilename, userId, conversationId)
        val bucket = s3Properties.bucketName

        val putRequest = PutObjectRequest.builder()
            .bucket(bucket)
            .key(key)
            .contentType(contentType)
            .contentLength(bytes.size.toLong())
            .build()

        s3Client.putObject(putRequest, RequestBody.fromBytes(bytes))
        log.debug("S3 upload success bucket={} key={} size={}", bucket, key, bytes.size)

        val presignedUrl = createPresignedUrl(key)
        UploadResult(key = key, presignedUrl = presignedUrl, contentType = contentType)
    }.subscribeOn(Schedulers.boundedElastic())

    /**
     * 저장된 객체에 대한 GET Presigned URL을 생성한다.
     */
    fun createPresignedUrl(key: String): String {
        val request = GetObjectRequest.builder()
            .bucket(s3Properties.bucketName)
            .key(key)
            .build()
        val presignRequest = GetObjectPresignRequest.builder()
            .signatureDuration(Duration.ofMinutes(s3Properties.presignedExpirationMinutes))
            .getObjectRequest(request)
            .build()
        val presigned: PresignedGetObjectRequest = s3Presigner.presignGetObject(presignRequest)
        return presigned.url().toExternalForm()
    }

    /**
     * S3 키로 객체를 읽어 바이트와 Content-Type을 반환한다.
     * 비전(이미지 분석) 요청 시 채팅 서비스에서 호출한다.
     */
    fun getObject(key: String): Mono<ObjectContent> = Mono.fromCallable {
        val request = GetObjectRequest.builder()
            .bucket(s3Properties.bucketName)
            .key(key)
            .build()
        val responseBytes: ResponseBytes<GetObjectResponse> =
            s3Client.getObject(request, ResponseTransformer.toBytes())
        val contentType = responseBytes.response().contentType() ?: "application/octet-stream"
        ObjectContent(responseBytes.asByteArray(), contentType)
    }.subscribeOn(Schedulers.boundedElastic())

    data class ObjectContent(val bytes: ByteArray, val contentType: String) {
        override fun equals(other: Any?) = (other is ObjectContent) && bytes.contentEquals(other.bytes) && contentType == other.contentType
        override fun hashCode() = 31 * bytes.contentHashCode() + contentType.hashCode()
    }

    /**
     * Conversation 도메인 정보가 있으면 {userId}/{conversationId}/{uuid}.{ext}, 없으면 {uuid}.{ext}
     * path 세그먼트는 슬래시 등 비허용 문자를 언더스코어로 치환한다.
     */
    private fun buildKey(originalFilename: String?, userId: String?, conversationId: String?): String {
        val extension = originalFilename?.substringAfterLast('.', "")?.takeIf { it.isNotBlank() }
            ?.let { ".$it" }
            ?: ""
        val fileName = "${UUID.randomUUID()}$extension"
        val prefix = when {
            !userId.isNullOrBlank() && !conversationId.isNullOrBlank() ->
                "${sanitizePathSegment(userId)}/${sanitizePathSegment(conversationId)}/"
            else -> ""
        }
        return prefix + fileName
    }

    private fun sanitizePathSegment(segment: String): String =
        segment.replace(Regex("[/\\\\]"), "_").trim().ifBlank { "unknown" }
}
