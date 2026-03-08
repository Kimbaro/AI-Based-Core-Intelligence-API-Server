package com.cantamony.aicoreintelligenceapi.database.repository.psql

import com.cantamony.aicoreintelligenceapi.database.entity.psql.Member
import org.springframework.data.repository.reactive.ReactiveCrudRepository
import reactor.core.publisher.Mono

interface MemberRepository : ReactiveCrudRepository<Member, Long> {

    fun findByLoginId(loginId: String): Mono<Member>

    fun findByToken(token: String): Mono<Member>

    fun existsByLoginId(loginId: String): Mono<Boolean>
}
