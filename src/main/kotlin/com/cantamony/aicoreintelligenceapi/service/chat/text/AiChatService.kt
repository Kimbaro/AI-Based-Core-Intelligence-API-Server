package com.cantamony.aicoreintelligenceapi.service.chat.text

import com.cantamony.aicoreintelligenceapi.database.repository.redis.ai.ChatMemoryAdapter
import com.cantamony.aicoreintelligenceapi.service.chat.support.OllamaOptionsFactory
import com.cantamony.aicoreintelligenceapi.service.search.SearchCredentials
import com.cantamony.aicoreintelligenceapi.service.search.SearchRagContextFormatter
import com.cantamony.aicoreintelligenceapi.service.search.SearchResultItem
import com.cantamony.aicoreintelligenceapi.service.search.SearchService
import com.cantamony.aicoreintelligenceapi.service.search.SearchIntentRouter
import com.cantamony.aicoreintelligenceapi.service.search.SnowiiRagComposer
import com.cantamony.aicoreintelligenceapi.service.search.SnowiiStreamEvent
import com.cantamony.aicoreintelligenceapi.service.search.SnowiiSseFormatter
import com.cantamony.aicoreintelligenceapi.service.storage.S3Service
import com.fasterxml.jackson.databind.ObjectMapper
import org.springframework.ai.chat.client.ChatClient
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor
import org.springframework.ai.chat.memory.ChatMemory
import org.springframework.ai.chat.messages.AssistantMessage
import org.springframework.ai.chat.messages.UserMessage
import org.springframework.ai.chat.model.ChatModel
import org.springframework.core.io.ByteArrayResource
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.util.MimeTypeUtils
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

@Service
class AiChatService(
    chatModel: ChatModel,
    chatClientBuilder: ChatClient.Builder,
    private val chatMemoryAdapter: ChatMemoryAdapter,
    private val ollamaOptionsFactory: OllamaOptionsFactory,
    private val s3Service: S3Service,
    private val searchIntentRouter: SearchIntentRouter,
    private val searchService: SearchService,
    private val snowiiRagComposer: SnowiiRagComposer,
    private val objectMapper: ObjectMapper
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private val chatClient = ChatClient.builder(chatModel)
        .defaultSystem(SnowiiSystemPrompts.GUEST_SYSTEM)
        .build()

    private val chatClientWithMemory = chatClientBuilder
        .defaultSystem(SnowiiSystemPrompts.MEMBER_SYSTEM)
        .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemoryAdapter).build())
        .build()

    /**
     * 웹 검색이 필요한지 여부 (gemma4:e2b 라우터). 로그인 멤버 채팅 경로에서만 실사용.
     * 비로그인(게스트) [chatStateless]는 검색을 쓰지 않는다.
     */
    fun isSearchRequired(userMessage: String): Mono<Boolean> =
        searchIntentRouter.isSearchRequired(userMessage)

    /**
     * 대화 기억 없이 단발 응답. [structuredStream]이 true이면 SSE data 줄마다 JSON 이벤트(phase/content/meta).
     */
    fun chatStateless(
        conversationId: String,
        userMessage: String,
        temperature: Double?,
        structuredStream: Boolean = false,
        searchCredentials: SearchCredentials = SearchCredentials.EMPTY
    ): Flux<String> {
        val options = ollamaOptionsFactory.guestOptions(temperature)
        if (structuredStream) {
            return chatStatelessStructured(userMessage, options, searchCredentials)
        }
        val chunks = mutableListOf<String>()
        return guestPlainFlux(userMessage, options, searchCredentials)
            .subscribeOn(Schedulers.boundedElastic())
            .doOnNext { chunks.add(it) }
            .doOnComplete {
                val assistantContent = chunks.joinToString("")
                chatMemoryAdapter.add("unknown", listOf(UserMessage(userMessage), AssistantMessage(assistantContent)))
            }
    }

    private fun chatStatelessStructured(
        userMessage: String,
        options: org.springframework.ai.ollama.api.OllamaChatOptions,
        searchCredentials: SearchCredentials
    ): Flux<String> {
        val assistantAccum = StringBuilder()
        return Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "analyzing_intent")))
            .concatWith(
                searchIntentRouter.isSearchRequired(userMessage).flatMapMany { need ->
                    if (!need) {
                        log.info("SnowiiRAG: step=generation path=guest_structured mode=direct")
                        Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "direct")))
                            .concatWith(
                                plainGuestFlux(userMessage, options)
                                    .doOnNext { assistantAccum.append(it) }
                                    .map { sse(SnowiiStreamEvent(type = "content", delta = it)) }
                            )
                            .concatWith(Flux.just(sse(SnowiiStreamEvent(type = "meta", searchBased = false, sources = null))))
                    } else {
                        log.info("SnowiiRAG: step=retrieval path=guest_structured mode=search")
                        Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "searching_web")))
                            .concatWith(
                                searchService.searchAll(userMessage, searchCredentials).flatMapMany { items ->
                                    log.info(
                                        "SnowiiRAG: step=retrieval_merged path=guest_structured itemCount={} empty={}",
                                        items.size,
                                        items.isEmpty()
                                    )
                                    if (items.isEmpty()) {
                                        Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "generating")))
                                            .concatWith(
                                                guestRagFlux(
                                                    userMessage,
                                                    "",
                                                    emptyList(),
                                                    SnowiiRagComposer.NO_SEARCH_RESULTS_NOTICE,
                                                    options
                                                )
                                                    .doOnNext { assistantAccum.append(it) }
                                                    .map { sse(SnowiiStreamEvent(type = "content", delta = it)) }
                                            )
                                            .concatWith(Flux.just(sse(SnowiiStreamEvent(type = "meta", searchBased = false, sources = null))))
                                    } else {
                                        snowiiRagComposer.summarizeSearchResults(userMessage, items).flatMapMany { summary ->
                                            Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "generating")))
                                                .concatWith(
                                                    guestRagFlux(
                                                        userMessage,
                                                        summary,
                                                        items,
                                                        null,
                                                        options
                                                    )
                                                        .doOnNext { assistantAccum.append(it) }
                                                        .map { sse(SnowiiStreamEvent(type = "content", delta = it)) }
                                                )
                                                .concatWith(metaFlux(searchBased = true, items))
                                        }
                                    }
                                }
                            )
                    }
                }
            )
            .subscribeOn(Schedulers.boundedElastic())
            .doOnComplete {
                val text = assistantAccum.toString()
                chatMemoryAdapter.add("unknown", listOf(UserMessage(userMessage), AssistantMessage(text)))
            }
    }

    private fun metaFlux(searchBased: Boolean, items: List<SearchResultItem>): Flux<String> {
        val sources = items.map {
            SnowiiStreamEvent.SourceRef(title = it.title, url = it.url, source = it.source.name)
        }
        return Flux.just(sse(SnowiiStreamEvent(type = "meta", searchBased = searchBased, sources = sources)))
    }

    private fun sse(ev: SnowiiStreamEvent): String = SnowiiSseFormatter.line(objectMapper, ev)

    private fun plainGuestFlux(userMessage: String, options: org.springframework.ai.ollama.api.OllamaChatOptions): Flux<String> =
        Flux.defer {
            chatClient.prompt()
                .user(userMessage)
                .options(options)
                .stream()
                .content()
        }

    private fun guestPlainFlux(
        userMessage: String,
        options: org.springframework.ai.ollama.api.OllamaChatOptions,
        searchCredentials: SearchCredentials
    ): Flux<String> =
        searchIntentRouter.isSearchRequired(userMessage)
            .flatMapMany { need ->
                if (!need) {
                    log.info("SnowiiRAG: step=generation path=guest_plain mode=direct")
                    plainGuestFlux(userMessage, options)
                } else {
                    log.info("SnowiiRAG: step=retrieval path=guest_plain mode=search")
                    searchService.searchAll(userMessage, searchCredentials).flatMapMany { items ->
                        log.info(
                            "SnowiiRAG: step=retrieval_merged path=guest_plain itemCount={} empty={}",
                            items.size,
                            items.isEmpty()
                        )
                        if (items.isEmpty()) {
                            guestRagFlux(
                                userMessage,
                                "",
                                emptyList(),
                                SnowiiRagComposer.NO_SEARCH_RESULTS_NOTICE,
                                options
                            )
                        } else {
                            snowiiRagComposer.summarizeSearchResults(userMessage, items).flatMapMany { summary ->
                                guestRagFlux(userMessage, summary, items, null, options)
                            }
                        }
                    }
                }
            }

    private fun guestRagFlux(
        userMessage: String,
        summary: String,
        items: List<SearchResultItem>,
        emptyNotice: String?,
        options: org.springframework.ai.ollama.api.OllamaChatOptions
    ): Flux<String> {
        val userBlock = buildRagUserBlock(userMessage, summary, items, emptyNotice)
        log.info(
            "SnowiiRAG: step=context_assembly path=guest userBlockChars={} itemCount={} hasEmptyNotice={}",
            userBlock.length,
            items.size,
            emptyNotice != null
        )
        val system = SnowiiSystemPrompts.GUEST_SYSTEM + "\n\n" + SnowiiRagComposer.ragSystemSupplement()
        log.info("SnowiiRAG: step=generation path=guest mode=rag_stream")
        return Flux.defer {
            chatClient.prompt()
                .system(system)
                .user(userBlock)
                .options(options)
                .stream()
                .content()
        }
    }

    fun chatStream(
        userId: String,
        conversationId: String,
        userMessage: String,
        temperature: Double?,
        imageKeys: List<String>? = null,
        structuredStream: Boolean = false,
        searchCredentials: SearchCredentials = SearchCredentials.EMPTY
    ): Flux<String> {
        val storageKey = "$userId:$conversationId"
        val keys = imageKeys?.filter { it.isNotBlank() } ?: emptyList()
        val options = if (keys.isEmpty()) ollamaOptionsFactory.premiumMemberOptions(temperature)
        else ollamaOptionsFactory.visionOptions(temperature)

        val textAndImagesMono: Mono<Pair<String, List<S3Service.ObjectContent>>> =
            if (keys.isEmpty()) {
                Mono.just(userMessage to emptyList())
            } else {
                Flux.fromIterable(keys)
                    .flatMap { key -> s3Service.getObject(key) }
                    .collectList()
                    .map { contents -> userMessage to contents }
            }

        return chatMemoryAdapter.setPendingImageKeys(storageKey, keys)
            .then(textAndImagesMono)
            .flatMapMany { (text, imageContents) ->
                if (imageContents.isNotEmpty()) {
                    return@flatMapMany visionFlux(storageKey, text, imageContents, options)
                }
                if (structuredStream) {
                    memberStructuredFlux(storageKey, text, options, searchCredentials)
                } else {
                    memberPlainFlux(storageKey, text, options, searchCredentials)
                }
            }
            .subscribeOn(Schedulers.boundedElastic())
    }

    private fun visionFlux(
        storageKey: String,
        text: String,
        imageContents: List<S3Service.ObjectContent>,
        options: org.springframework.ai.ollama.api.OllamaChatOptions
    ): Flux<String> {
        val visionPrompt = text.takeIf { it.isNotBlank() } ?: "이 이미지를 분석해주세요."
        return Flux.defer<String> {
            chatClientWithMemory.prompt()
                .user { spec ->
                    spec.text(visionPrompt)
                    imageContents.forEach { content ->
                        val mimeType = try {
                            MimeTypeUtils.parseMimeType(content.contentType)
                        } catch (_: Exception) {
                            MimeTypeUtils.parseMimeType("image/png")
                        }
                        spec.media(mimeType, ByteArrayResource(content.bytes))
                    }
                }
                .options(options)
                .advisors { advisor -> advisor.param(ChatMemory.CONVERSATION_ID, storageKey) }
                .stream()
                .content()
        }
    }

    private fun memberPlainFlux(
        storageKey: String,
        userMessage: String,
        options: org.springframework.ai.ollama.api.OllamaChatOptions,
        searchCredentials: SearchCredentials
    ): Flux<String> =
        searchIntentRouter.isSearchRequired(userMessage)
            .flatMapMany { need ->
                if (!need) {
                    log.info("SnowiiRAG: step=generation path=member_plain mode=direct")
                    Flux.defer {
                        chatClientWithMemory.prompt()
                            .user(userMessage)
                            .options(options)
                            .advisors { advisor -> advisor.param(ChatMemory.CONVERSATION_ID, storageKey) }
                            .stream()
                            .content()
                    }
                } else {
                    log.info("SnowiiRAG: step=retrieval path=member_plain mode=search")
                    searchService.searchAll(userMessage, searchCredentials).flatMapMany { items ->
                        log.info(
                            "SnowiiRAG: step=retrieval_merged path=member_plain itemCount={} empty={}",
                            items.size,
                            items.isEmpty()
                        )
                        if (items.isEmpty()) {
                            memberRagFlux(
                                storageKey,
                                userMessage,
                                "",
                                emptyList(),
                                SnowiiRagComposer.NO_SEARCH_RESULTS_NOTICE,
                                options
                            )
                        } else {
                            snowiiRagComposer.summarizeSearchResults(userMessage, items).flatMapMany { summary ->
                                memberRagFlux(storageKey, userMessage, summary, items, null, options)
                            }
                        }
                    }
                }
            }

    private fun memberRagFlux(
        storageKey: String,
        userMessage: String,
        summary: String,
        items: List<SearchResultItem>,
        emptyNotice: String?,
        options: org.springframework.ai.ollama.api.OllamaChatOptions
    ): Flux<String> {
        val userBlock = buildRagUserBlock(userMessage, summary, items, emptyNotice)
        log.info(
            "SnowiiRAG: step=context_assembly path=member userBlockChars={} itemCount={} hasEmptyNotice={}",
            userBlock.length,
            items.size,
            emptyNotice != null
        )
        val system = SnowiiSystemPrompts.MEMBER_SYSTEM + "\n\n" + SnowiiRagComposer.ragSystemSupplement()
        log.info("SnowiiRAG: step=generation path=member mode=rag_stream")
        return Flux.defer {
            chatClientWithMemory.prompt()
                .system(system)
                .user(userBlock)
                .options(options)
                .advisors { advisor -> advisor.param(ChatMemory.CONVERSATION_ID, storageKey) }
                .stream()
                .content()
        }
    }

    private fun memberStructuredFlux(
        storageKey: String,
        userMessage: String,
        options: org.springframework.ai.ollama.api.OllamaChatOptions,
        searchCredentials: SearchCredentials
    ): Flux<String> =
        Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "analyzing_intent")))
            .concatWith(
                searchIntentRouter.isSearchRequired(userMessage).flatMapMany { need ->
                    if (!need) {
                        log.info("SnowiiRAG: step=generation path=member_structured mode=direct")
                        Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "direct")))
                            .concatWith(
                                Flux.defer {
                                    chatClientWithMemory.prompt()
                                        .user(userMessage)
                                        .options(options)
                                        .advisors { advisor -> advisor.param(ChatMemory.CONVERSATION_ID, storageKey) }
                                        .stream()
                                        .content()
                                }
                                    .map { sse(SnowiiStreamEvent(type = "content", delta = it)) }
                            )
                            .concatWith(Flux.just(sse(SnowiiStreamEvent(type = "meta", searchBased = false, sources = null))))
                    } else {
                        log.info("SnowiiRAG: step=retrieval path=member_structured mode=search")
                        Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "searching_web")))
                            .concatWith(
                                searchService.searchAll(userMessage, searchCredentials).flatMapMany { items ->
                                    log.info(
                                        "SnowiiRAG: step=retrieval_merged path=member_structured itemCount={} empty={}",
                                        items.size,
                                        items.isEmpty()
                                    )
                                    if (items.isEmpty()) {
                                        Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "generating")))
                                            .concatWith(
                                                memberRagFlux(
                                                    storageKey,
                                                    userMessage,
                                                    "",
                                                    emptyList(),
                                                    SnowiiRagComposer.NO_SEARCH_RESULTS_NOTICE,
                                                    options
                                                )
                                                    .map { sse(SnowiiStreamEvent(type = "content", delta = it)) }
                                            )
                                            .concatWith(
                                                Flux.just(
                                                    sse(
                                                        SnowiiStreamEvent(
                                                            type = "meta",
                                                            searchBased = false,
                                                            sources = null
                                                        )
                                                    )
                                                )
                                            )
                                    } else {
                                        snowiiRagComposer.summarizeSearchResults(userMessage, items).flatMapMany { summary ->
                                            Flux.just(sse(SnowiiStreamEvent(type = "phase", phase = "generating")))
                                                .concatWith(
                                                    memberRagFlux(
                                                        storageKey,
                                                        userMessage,
                                                        summary,
                                                        items,
                                                        null,
                                                        options
                                                    )
                                                        .map { sse(SnowiiStreamEvent(type = "content", delta = it)) }
                                                )
                                                .concatWith(
                                                    Flux.just(
                                                        sse(
                                                            SnowiiStreamEvent(
                                                                type = "meta",
                                                                searchBased = true,
                                                                sources = items.map {
                                                                    SnowiiStreamEvent.SourceRef(
                                                                        title = it.title,
                                                                        url = it.url,
                                                                        source = it.source.name
                                                                    )
                                                                }
                                                            )
                                                        )
                                                    )
                                                )
                                        }
                                    }
                                }
                            )
                    }
                }
            )

    private fun buildRagUserBlock(
        userMessage: String,
        summary: String,
        items: List<SearchResultItem>,
        emptyNotice: String?
    ): String = buildString {
        if (emptyNotice != null) {
            appendLine("[안내]")
            appendLine(emptyNotice)
            appendLine()
        }
        appendLine("[검색 요약]")
        appendLine(summary.ifBlank { "(요약 없음)" })
        appendLine()
        appendLine("[멀티소스 RAG 컨텍스트]")
        appendLine(SearchRagContextFormatter.build(items))
        appendLine()
        appendLine("[사용자 질문]")
        appendLine(userMessage)
    }
}
