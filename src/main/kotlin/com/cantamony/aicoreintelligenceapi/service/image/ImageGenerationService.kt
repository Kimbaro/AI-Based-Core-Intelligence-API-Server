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
import java.io.ByteArrayInputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/**
 * "이미지 생성" / "이미지 수정(img2img)" 파이프라인:
 * - 생성: 한글 입력 → 영어 프롬프트 변환 → x/z-image-turbo:latest로 이미지 생성
 * - 수정: 한글 입력 + 참조 이미지(S3 key) → 영어 프롬프트 변환 → x/z-image-turbo:latest에 이미지+프롬프트 전달 (img2img)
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
     * 사용자 채팅 입력을 영어 프롬프트로 변환 (gemma4:e2b) — 이미지 생성용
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
     * 영어 프롬프트로 이미지 생성 (x/z-image-turbo:latest). Ollama에 `width`·`height`를 함께 전달해 비율을 맞춘다.
     */
    fun generateImage(
        englishPrompt: String,
        width: Int = OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH,
        height: Int? = null
    ): Mono<ByteArray> {
        val h = height ?: width
        val body = mapOf(
            "model" to OllamaOptionsFactory.MODEL_IMAGE_GEN,
            "prompt" to englishPrompt,
            "stream" to false,
            "width" to width,
            "height" to h
        )
        return ollamaWebClient.post()
            .uri("/api/generate")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body)
            .retrieve()
            .bodyToMono(OllamaGenerateResponse::class.java)
            .flatMap { res -> decodeOllamaImage(res, "image generation") }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnSuccess { log.debug("Image generated, size={} bytes", it?.size) }
            .doOnError { log.warn("Image generation failed", it) }
    }

    /**
     * 한글(또는 사용자 입력) → 영어 프롬프트 변환 후 이미지 생성.
     * @param height null이면 [width]와 동일(정사각형).
     */
    fun generateFromUserPrompt(
        userPrompt: String,
        width: Int = OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH,
        height: Int? = null
    ): Mono<ByteArray> =
        translateToEnglishPrompt(userPrompt)
            .flatMap { englishPrompt -> generateImage(englishPrompt, width, height) }

    /**
     * 참조 이미지 + 영어 프롬프트로 이미지 수정(img2img). Ollama /api/generate에 images 배열 전달.
     */
    fun generateImageWithReference(
        englishPrompt: String,
        referenceImageBytes: ByteArray,
        width: Int = OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH,
        height: Int? = null
    ): Mono<ByteArray> {
        val h = height ?: width
        val base64Image = Base64.getEncoder().encodeToString(referenceImageBytes)
        val body = mapOf(
            "model" to OllamaOptionsFactory.MODEL_IMAGE_GEN,
            "prompt" to englishPrompt,
            "stream" to false,
            "width" to width,
            "height" to h,
            "images" to listOf(base64Image)
        )
        return ollamaWebClient.post()
            .uri("/api/generate")
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(body)
            .retrieve()
            .bodyToMono(OllamaGenerateResponse::class.java)
            .flatMap { res -> decodeOllamaImage(res, "img2img") }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnSuccess { log.debug("Image edited (img2img), size={} bytes", it?.size) }
            .doOnError { log.warn("Image edit (img2img) failed", it) }
    }

    private fun decodeOllamaImage(res: OllamaGenerateResponse, label: String): Mono<ByteArray> {
        val base64 = res.image?.takeIf { it.isNotBlank() }
            ?: res.images?.firstOrNull()?.takeIf { it.isNotBlank() }
        if (base64.isNullOrBlank()) {
            val msg = buildString {
                append("Ollama ")
                append(label)
                append(" returned no image data.")
                if (!res.error.isNullOrBlank()) append(" error=").append(res.error.take(200))
                if (res.done != null) append(" done=").append(res.done)
                if (!res.response.isNullOrBlank()) append(" response=").append(res.response.take(200))
            }
            return Mono.error(IllegalStateException(msg))
        }
        return try {
            Mono.just(Base64.getDecoder().decode(base64))
        } catch (e: IllegalArgumentException) {
            Mono.error(IllegalArgumentException("Invalid base64 image from Ollama ($label)", e))
        }
    }

    /**
     * 사용자 입력(한글) + S3 참조 이미지 키 → 영어 프롬프트 변환 후 img2img.
     * [width]·[height]가 모두 null이면 참조 이미지 픽셀 비율을 유지한 채 긴 변을 [OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH](460p)로 맞춘다.
     * 하나라도 지정되면 [resolveImageDimensions]와 동일 규칙.
     */
    fun editFromUserPrompt(
        userPrompt: String,
        imageKey: String,
        width: Int? = null,
        height: Int? = null
    ): Mono<ByteArray> =
        s3Service.getObject(imageKey)
            .flatMap { content ->
                val (tw, th) = resolveImg2ImgDimensions(content.bytes, width, height)
                log.debug(
                    "img2img out={}x{} explicitSize={}",
                    tw,
                    th,
                    width != null || height != null
                )
                translateToEnglishPromptForEdit(userPrompt)
                    .flatMap { englishPrompt ->
                        generateImageWithReference(englishPrompt, content.bytes, tw, th)
                    }
            }

    /**
     * 참조 바이트에서 가로·세로를 읽고, 비율 유지 + 긴 변 [longEdgePx] (기본 460p) 로 스케일.
     */
    private fun dimensionsFromReferenceAspectRatio(
        refW: Int,
        refH: Int,
        longEdgePx: Int = OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH
    ): Pair<Int, Int> {
        require(refW > 0 && refH > 0)
        val r = refW.toDouble() / refH
        val longEdge = longEdgePx.coerceIn(MIN_DIM, MAX_DIM)
        return if (refW >= refH) {
            val w = longEdge
            val h = (w / r).roundToInt().coerceIn(MIN_DIM, MAX_DIM)
            w to h
        } else {
            val h = longEdge
            val w = (h * r).roundToInt().coerceIn(MIN_DIM, MAX_DIM)
            w to h
        }
    }

    private fun readRasterDimensions(bytes: ByteArray): Pair<Int, Int>? =
        try {
            ByteArrayInputStream(bytes).use { stream ->
                val bi = ImageIO.read(stream) ?: return null
                if (bi.width <= 0 || bi.height <= 0) return null
                bi.width to bi.height
            }
        } catch (e: Exception) {
            log.warn("참조 이미지 크기를 읽지 못함: {}", e.message)
            null
        }

    private fun resolveImg2ImgDimensions(bytes: ByteArray, width: Int?, height: Int?): Pair<Int, Int> {
        val explicit = width != null || height != null
        if (explicit) {
            return resolveImageDimensions(width, height)
        }
        val ref = readRasterDimensions(bytes)
        return if (ref != null) {
            dimensionsFromReferenceAspectRatio(ref.first, ref.second, OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH)
        } else {
            resolveImageDimensions(null, null)
        }
    }

    companion object {
        private const val MIN_DIM = 256
        private const val MAX_DIM = 2048

        /**
         * API에서 전달된 가로·세로를 해석해 Ollama에 넘길 픽셀 크기로 맞춘다.
         * - 둘 다 없음: 기본 정사각형 ([OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH])
         * - 하나만 있음: 정사각형으로 간주
         * - 둘 다 있음: 해당 비율(픽셀은 [MIN_DIM]~[MAX_DIM]로 클램프)
         */
        fun resolveImageDimensions(width: Int?, height: Int?): Pair<Int, Int> {
            val def = OllamaOptionsFactory.DEFAULT_IMAGE_WIDTH
            val (w, h) = when {
                width != null && height != null -> width to height
                width != null -> width to width
                height != null -> height to height
                else -> def to def
            }
            return clampDim(w) to clampDim(h)
        }

        private fun clampDim(n: Int): Int = n.coerceIn(MIN_DIM, MAX_DIM)
    }
}

/** Ollama /api/generate 응답 (이미지 생성 시 images[] 또는 image에 base64) */
private data class OllamaGenerateResponse(
    val response: String? = null,
    val done: Boolean? = null,
    val error: String? = null,
    @JsonProperty("image") val image: String? = null,
    @JsonProperty("images") val images: List<String>? = null
)
