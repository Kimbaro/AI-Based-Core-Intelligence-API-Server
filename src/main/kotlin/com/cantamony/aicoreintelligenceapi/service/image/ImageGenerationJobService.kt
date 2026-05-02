package com.cantamony.aicoreintelligenceapi.service.image

import com.cantamony.aicoreintelligenceapi.service.storage.S3Service
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.ReactiveRedisTemplate
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Service
class ImageGenerationJobService(
    private val redisTemplate: ReactiveRedisTemplate<String, String>,
    private val objectMapper: ObjectMapper,
    private val imageGenerationService: ImageGenerationService,
    private val s3Service: S3Service
) {
    private val log = LoggerFactory.getLogger(javaClass)

    data class JobCreated(val jobId: String)

    enum class Status { QUEUED, RUNNING, SUCCEEDED, FAILED }

    data class ImageJob(
        val jobId: String,
        val status: Status,
        val createdAt: Instant,
        val updatedAt: Instant,
        val error: String? = null,
        val resultKey: String? = null
    )

    private fun redisKey(jobId: String) = "$REDIS_KEY_PREFIX$jobId"

    fun enqueueGenerate(prompt: String, width: Int, height: Int): Mono<JobCreated> {
        val jobId = UUID.randomUUID().toString()
        val now = Instant.now()
        val initial = ImageJob(jobId = jobId, status = Status.QUEUED, createdAt = now, updatedAt = now)
        val json = objectMapper.writeValueAsString(initial)
        return redisTemplate.opsForValue()
            .set(redisKey(jobId), json, JOB_TTL)
            .flatMap {
                runGenerateJob(jobId, prompt, width, height)
                Mono.just(JobCreated(jobId))
            }
    }

    fun getJob(jobId: String): Mono<ImageJob> =
        redisTemplate.opsForValue()
            .get(redisKey(jobId))
            .switchIfEmpty(Mono.error(IllegalArgumentException("job not found")))
            .map { objectMapper.readValue(it, ImageJob::class.java) }

    private fun saveJob(job: ImageJob): Mono<Boolean> =
        redisTemplate.opsForValue()
            .set(redisKey(job.jobId), objectMapper.writeValueAsString(job), JOB_TTL)

    fun getResultPng(jobId: String): Mono<ByteArray> =
        getJob(jobId).flatMap { job ->
            when (job.status) {
                Status.SUCCEEDED -> {
                    val key = job.resultKey
                    if (key.isNullOrBlank()) Mono.error(IllegalStateException("job has no resultKey"))
                    else s3Service.getObject(key).map { it.bytes }
                }
                Status.FAILED -> Mono.error(IllegalStateException(job.error ?: "image generation failed"))
                else -> Mono.error(IllegalStateException("job not finished"))
            }
        }

    private fun runGenerateJob(jobId: String, prompt: String, width: Int, height: Int) {
        val startedAt = Instant.now()
        val startUpdate = ImageJob(
            jobId = jobId,
            status = Status.RUNNING,
            createdAt = startedAt,
            updatedAt = startedAt
        )
        saveJob(startUpdate)
            .then(
                imageGenerationService.generateFromUserPrompt(prompt, width, height)
                    .flatMap { pngBytes ->
                        s3Service.upload(
                            bytes = pngBytes,
                            contentType = MediaType.IMAGE_PNG_VALUE,
                            originalFilename = "generated.png",
                            userId = null,
                            conversationId = null
                        ).map { upload -> pngBytes to upload.key }
                    }
                    .flatMap { (_, key) ->
                        val done = startUpdate.copy(
                            status = Status.SUCCEEDED,
                            updatedAt = Instant.now(),
                            resultKey = key,
                            error = null
                        )
                        saveJob(done)
                    }
                    .onErrorResume { t ->
                        val msg = (t.message ?: t.javaClass.simpleName).take(500)
                        log.warn("Image job failed jobId={} msg={}", jobId, msg, t)
                        getJob(jobId)
                            .onErrorReturn(startUpdate)
                            .flatMap { current ->
                                saveJob(
                                    current.copy(
                                        status = Status.FAILED,
                                        updatedAt = Instant.now(),
                                        error = msg
                                    )
                                )
                            }
                    }
            )
            .subscribeOn(Schedulers.boundedElastic())
            .subscribe(
                { log.debug("Image job completed jobId={}", jobId) },
                { e -> log.warn("Image job pipeline terminated jobId={}", jobId, e) }
            )
    }

    companion object {
        private const val REDIS_KEY_PREFIX = "ai:imagejob:"
        private val JOB_TTL: Duration = Duration.ofHours(6)
    }
}

