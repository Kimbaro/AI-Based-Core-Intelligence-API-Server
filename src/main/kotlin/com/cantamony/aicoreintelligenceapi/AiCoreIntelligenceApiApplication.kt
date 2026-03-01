package com.cantamony.aicoreintelligenceapi

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication
import org.springframework.scheduling.annotation.EnableScheduling

@SpringBootApplication
@EnableScheduling
class AiCoreIntelligenceApiApplication

fun main(args: Array<String>) {
    runApplication<AiCoreIntelligenceApiApplication>(*args)
}
