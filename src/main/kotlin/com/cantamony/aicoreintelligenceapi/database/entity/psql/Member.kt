package com.cantamony.aicoreintelligenceapi.database.entity.psql

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant

@Table("member")
data class Member(
    @Id
    val id: Long? = null,
    @Column("login_id")
    val loginId: String,
    @Column("password_hash")
    val passwordHash: String,
    val token: String,
    @Column("display_name")
    val displayName: String? = null,
    @Column("created_at")
    val createdAt: Instant = Instant.now(),
    @Column("updated_at")
    val updatedAt: Instant = Instant.now()
)
