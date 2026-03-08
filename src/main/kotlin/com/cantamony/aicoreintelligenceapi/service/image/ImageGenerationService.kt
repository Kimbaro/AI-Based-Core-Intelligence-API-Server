package com.cantamony.aicoreintelligenceapi.service.image

import com.cantamony.aicoreintelligenceapi.service.chat.support.OllamaOptionsFactory
import com.cantamony.aicoreintelligenceapi.service.storage.S3Service
import com.fasterxml.jackson.annotation.JsonProperty
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.model.ChatModel
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.bodyToMono
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers
import java.util.Base64

/**
 * "이미지 생성" / "이미지 수정(img2img)" 파이프라인:
 * - 생성: 한글 입력 → 영어 프롬프트 변환 → x/flux2-klein:4b로 이미지 생성
 * - 수정: 한글 입력 + 참조 이미지(S3 key) → 영어 프롬프트 변환 → x/flux2-klein:4b에 이미지+프롬프트 전달 (img2img)
 */
@Service
class ImageGenerationService(
    chatModel: ChatModel,
    private val ollamaOptionsFactory: OllamaOptionsFactory,
    @Qualifier("ollamaWebClient") private val ollamaWebClient: WebClient,
    private val s3Service: S3Service
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val promptTranslateClient: ChatClient = ChatClient.builder(chatModel)
        .defaultSystem(
            """
            You are a prompt translator for image generation.
            Convert the user's message (in Korean or any language) into a single, detailed English prompt suitable for image generation (e.g. FLUX).
            Include style, composition, lighting, and mood if the user did not specify.
            Output only the English prompt. No explanations, quotes, or extra text.
            """.trimIndent()
        )
        .build()

    /** 이미지 수정(img2img) 전용: 참조 이미지의 인물/대상을 유지하고 요청한 부분만 바꾸도록 프롬프트 생성 */
    private val promptTranslateForEditClient: ChatClient = ChatClient.builder(chatModel)
        .defaultSystem(
            """
            You are a prompt translator for image editing (img2img). A reference image will be sent separately to the image model.
            The user's message describes how to EDIT that reference image (e.g. "different pose", "change background", "same person, different expression").
            Your task: output a single English prompt that (1) explicitly keeps the SAME subject, person, character, or scene from the reference image, and (2) applies ONLY the requested change (e.g. different pose, different background, same face different angle).
            Examples: for "다른 포즈로" → "Same person as in the reference image, same face and body, only change the pose to a different natural pose."; for "배경만 바다로" → "Keep the same subject and person from the reference image unchanged, only replace the background with an ocean or beach scene."
            Output only the English prompt. No explanations, quotes, or extra text.
            """.trimIndent()
        )
        .build()

    /**
     * 사용자 채팅 입력을 영어 프롬프트로 변환 (gemma2:2b) — 이미지 생성용
     */
    fun translateToEnglishPrompt(userInput: String): Mono<String> =
        Mono.defer {
            val options = ollamaOptionsFactory.guestOptions(0.3)
            promptTranslateClient.prompt()
                .user(userInput)
                .options(options)
                .stream()
                .content()
                .collectList()
                .map { chunks -> chunks.joinToString("").trim() }
        }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnNext { en -> log.debug("Translated prompt: {}", en.take(100)) }

    /**
     * 이미지 수정(img2img)용: 참조 이미지 유지 + 요청한 변경만 반영하도록 영어 프롬프트 변환
     */
    fun translateToEnglishPromptForEdit(userInput: String): Mono<String> =
        Mono.defer {
            val options = ollamaOptionsFactory.guestOptions(0.3)
            promptTranslateForEditClient.prompt()
                .user(userInput)
                .options(options)
                .stream()
                .content()
                .collectList()
                .map { chunks -> chunks.joinToString("").trim() }
        }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnNext { en -> log.debug("Translated edit prompt: {}", en.take(150)) }

    /**
     * 영어 프롬프트로 이미지 생성 (x/flux2-klein:4b, width 512)
     */
    fun generateImage(englishPrompt: String, width: Int = OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH): Mono<ByteArray> {
        val body = mapOf(
            "model" to OllamaOptionsFactory.MODEL_IMAGE_GEN,
            "prompt" to englishPrompt,
            "stream" to false,
            "width" to width
        )
        return ollamaWebClient.post()
            .uri("/api/generate")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body)
            .retrieve()
            .bodyToMono(OllamaGenerateResponse::class.java)
            .flatMap { res ->
                val base64 = res.image
                if (base64.isNullOrBlank()) {
                    Mono.error(IllegalStateException("Ollama image generation returned no image data. done=${res.done}, response=${res.response?.take(200)}"))
                } else {
                    try {
                        Mono.just(Base64.getDecoder().decode(base64))
                    } catch (e: IllegalArgumentException) {
                        Mono.error(IllegalArgumentException("Invalid base64 image from Ollama", e))
                    }
                }
            }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnSuccess { log.debug("Image generated, size={} bytes", it?.size) }
            .doOnError { log.warn("Image generation failed", it) }
    }

    /**
     * 한글(또는 사용자 입력) → 영어 프롬프트 변환 후 이미지 생성
     */
    fun generateFromUserPrompt(userPrompt: String): Mono<ByteArray> =
        translateToEnglishPrompt(userPrompt)
            .flatMap { englishPrompt -> generateImage(englishPrompt) }

    /**
     * 참조 이미지 + 영어 프롬프트로 이미지 수정(img2img). Ollama /api/generate에 images 배열 전달.
     */
    fun generateImageWithReference(
        englishPrompt: String,
        referenceImageBytes: ByteArray,
        width: Int = OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH
    ): Mono<ByteArray> {
        val base64Image = Base64.getEncoder().encodeToString(referenceImageBytes)
        val body = mapOf(
            "model" to OllamaOptionsFactory.MODEL_IMAGE_GEN,
            "prompt" to englishPrompt,
            "stream" to false,
            "width" to width,
            "images" to listOf(base64Image)
        )
        return ollamaWebClient.post()
            .uri("/api/generate")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body)
            .retrieve()
            .bodyToMono(OllamaGenerateResponse::class.java)
            .flatMap { res ->
                val base64 = res.image
                if (base64.isNullOrBlank()) {
                    Mono.error(IllegalStateException("Ollama img2img returned no image data. done=${res.done}, response=${res.response?.take(200)}"))
                } else {
                    try {
                        Mono.just(Base64.getDecoder().decode(base64))
                    } catch (e: IllegalArgumentException) {
                        Mono.error(IllegalArgumentException("Invalid base64 image from Ollama", e))
                    }
                }
            }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnSuccess { log.debug("Image edited (img2img), size={} bytes", it?.size) }
            .doOnError { log.warn("Image edit (img2img) failed", it) }
    }

    /**
     * 사용자 입력(한글) + S3 참조 이미지 키 → 영어 프롬프트 변환 후 img2img
     */
    fun editFromUserPrompt(userPrompt: String, imageKey: String): Mono<ByteArray> =
        s3Service.getObject(imageKey)
            .flatMap { content ->
                translateToEnglishPromptForEdit(userPrompt)
                    .flatMap { englishPrompt -> generateImageWithReference(englishPrompt, content.bytes) }
            }
}

/** Ollama /api/generate 응답 (이미지 생성 시 image 필드에 base64) */
private data class OllamaGenerateResponse(
    val response: String? = null,
    val done: Boolean? = null,
    @JsonProperty("image") val image: String? = null
)
