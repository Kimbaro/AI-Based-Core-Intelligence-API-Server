package com.cantamony.aicoreintelligenceapi

import com.cantamony.aicoreintelligenceapi.config.IntegrationV2Properties
import com.cantamony.aicoreintelligenceapi.config.SearchProperties
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.runApplication
import org.springframework.scheduling.annotation.EnableScheduling

@SpringBootApplication
@EnableScheduling
@EnableConfigurationProperties(SearchProperties::class, IntegrationV2Properties::class)
class AiCoreIntelligenceApiApplication

fun main(args: Array<String>) {
    runApplication<AiCoreIntelligenceApiApplication>(*args)
}
