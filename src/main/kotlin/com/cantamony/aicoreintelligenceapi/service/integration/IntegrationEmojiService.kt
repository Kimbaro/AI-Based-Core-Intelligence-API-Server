package com.cantamony.aicoreintelligenceapi.service.integration

import com.cantamony.aicoreintelligenceapi.service.chat.support.OllamaOptionsFactory
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.model.ChatModel
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

@Service
class IntegrationEmojiService(
    chatModel: ChatModel,
    private val ollamaOptionsFactory: OllamaOptionsFactory,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val client = ChatClient.builder(chatModel)
        .defaultSystem(
            """
            You respond with ONLY a single JSON object, no markdown, no explanation.
            Given the user's message, pick exactly ONE Unicode emoji that best matches the tone or topic.
            Format: {"emoji":"<one emoji character or sequence>"}
            """.trimIndent()
        )
        .build()

    fun pickSingleEmoji(userMessage: String): Mono<String> =
        Mono.fromCallable {
            val raw = client.prompt()
                .user(userMessage)
                .options(ollamaOptionsFactory.intentRouterOptions(0.15))
                .call()
                .content()
                ?.trim()
                .orEmpty()
            val emoji = parseEmojiJson(raw)
            normalizeEmoji(emoji)
        }
            .subscribeOn(Schedulers.boundedElastic())
            .doOnError { log.warn("Integration emoji LLM failed", it) }
            .onErrorReturn(FALLBACK)

    private fun parseEmojiJson(raw: String): String {
        val json = stripMarkdownFence(raw)
        return try {
            val node: JsonNode = objectMapper.readTree(json)
            node.path("emoji").asText("").trim()
        } catch (e: Exception) {
            log.debug("Emoji JSON parse failed, raw={}", raw.take(200))
            ""
        }
    }

    private fun stripMarkdownFence(text: String): String {
        var t = text.trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```json").removePrefix("```").trim()
            val end = t.lastIndexOf("```")
            if (end >= 0) t = t.substring(0, end).trim()
        }
        return t
    }

    private fun normalizeEmoji(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return FALLBACK
        val firstToken = t.split(Regex("\\s+")).firstOrNull()?.take(32) ?: t.take(32)
        if (firstToken.isEmpty()) return FALLBACK
        val cps = firstToken.codePoints().toArray()
        if (cps.isEmpty()) return FALLBACK
        val n = minOf(cps.size, 8)
        return String(cps, 0, n)
    }

    companion object {
        private const val FALLBACK = "\uD83D\uDCAC" // 💬
    }
}
