package com.cantamony.aicoreintelligenceapi.service.search

import com.cantamony.aicoreintelligenceapi.service.chat.support.OllamaOptionsFactory
import org.slf4j.LoggerFactory
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.model.ChatModel
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

/**
 * gemma4:e2b로 [SEARCH] vs [DIRECT] 판별.
 */
@Component
class SearchIntentRouter(
    chatModel: ChatModel,
    private val ollamaOptionsFactory: OllamaOptionsFactory
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val intentClient = ChatClient.builder(chatModel).build()

    /**
     * @return true 이면 웹 검색 후 RAG, false 이면 기존 직접 답변.
     */
    fun isSearchRequired(userMessage: String): Mono<Boolean> {
        val trimmed = userMessage.trim()
        if (trimmed.isEmpty()) {
            log.info("SearchIntentRouter: empty message → searchRequired=false")
            return Mono.just(false)
        }
        if (explicitSearchKeyword(trimmed)) {
            log.info("SearchIntentRouter: explicit keyword → searchRequired=true")
            return Mono.just(true)
        }
        if (quickDirect(trimmed)) {
            log.info("SearchIntentRouter: quickDirect greeting/short → searchRequired=false messageLen={}", trimmed.length)
            return Mono.just(false)
        }
        return Mono.fromCallable {
            val required = classifyWithModel(trimmed)
            log.info("SearchIntentRouter: model classified searchRequired={} messageLen={}", required, trimmed.length)
            required
        }.subscribeOn(Schedulers.boundedElastic())
    }

    private fun explicitSearchKeyword(message: String): Boolean {
        val t = message.trimStart()
        if (t.startsWith("검색:", ignoreCase = true)) return true
        if (t.startsWith("[SEARCH]", ignoreCase = true)) return true
        return false
    }

    private fun quickDirect(message: String): Boolean {
        val t = message.trim()
        if (t.length > 40) return false
        val lower = t.lowercase()
        val greetings = setOf(
            "안녕", "안녕하세요", "안녕하셔요", "hi", "hello", "hey",
            "ㅎㅇ", "반가워", "반가워요", "고마워", "고마워요", "감사", "감사합니다",
            "thanks", "thank you"
        )
        if (lower in greetings) return true
        return false
    }

    private fun classifyWithModel(message: String): Boolean {
        val prompt = """
            당신은 질문 분류기입니다. 아래 사용자 메시지에 대해 웹 검색이 필요하면 SEARCH, 아니면 DIRECT만 한 줄로 출력하세요.

            SEARCH: 최신 뉴스, 실거래가, 환율·주가, 날짜/시간, 공식 수치·법령·고시, 팩트체크, 지금 시점의 정책/이벤트
            DIRECT: 인사, 감사, 잡담, 창작·상상, 일반 상식 위주로 충분한 설명, 코드/글 작성 요청(외부 최신 사실 불필요)

            사용자 메시지:
            """
            .trimIndent() + "\n\"\"\"\n" + message + "\n\"\"\"\n\n출력 (SEARCH 또는 DIRECT만):"

        val raw = intentClient.prompt()
            .user(prompt)
            .options(ollamaOptionsFactory.intentRouterOptions())
            .call()
            .content()
            ?.trim()
            ?.uppercase()
            ?: ""
        return when {
            raw.contains("SEARCH") && !raw.contains("DIRECT") -> true
            raw.startsWith("SEARCH") -> true
            else -> false
        }
    }
}
