package com.cantamony.aicoreintelligenceapi.service.auth

import com.cantamony.aicoreintelligenceapi.database.entity.psql.Member
import com.cantamony.aicoreintelligenceapi.database.repository.psql.MemberRepository
import org.slf4j.LoggerFactory
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import reactor.core.publisher.Mono
import java.util.UUID

@Service
class AuthService(
    private val memberRepository: MemberRepository,
    private val passwordEncoder: PasswordEncoder
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 회원가입: loginId, password로 계정 생성. token(UUID)은 서버가 1회 발급해 반환.
     */
    fun register(loginId: String, password: String, displayName: String? = null): Mono<LoginResult> {
        val trimmedLoginId = loginId.trim()
        if (trimmedLoginId.isBlank()) {
            return Mono.error(ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "loginId는 필수입니다."))
        }
        if (password.isBlank()) {
            return Mono.error(ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "password는 필수입니다."))
        }
        return memberRepository.existsByLoginId(trimmedLoginId)
            .flatMap { exists ->
                if (exists) {
                    Mono.error(ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT, "이미 사용 중인 아이디입니다."))
                } else {
                    val token = UUID.randomUUID().toString()
                    val hash = passwordEncoder.encode(password) ?: throw IllegalStateException("password encode returned null")
                    val member = Member(
                        loginId = trimmedLoginId,
                        passwordHash = hash,
                        token = token,
                        displayName = displayName?.trim()?.takeIf { it.isNotBlank() }
                    )
                    memberRepository.save(member)
                        .map { LoginResult(userId = it.token, token = it.token, displayName = it.displayName) }
                        .doOnSuccess { log.info("회원가입 완료 loginId={}", trimmedLoginId) }
                }
            }
    }

    /**
     * 로그인: (loginId + password) 또는 token으로 검증 후 userId(= token) 반환.
     */
    fun login(loginId: String?, password: String?, token: String?): Mono<LoginResult> {
        return when {
            !token.isNullOrBlank() -> loginByToken(token.trim())
            !loginId.isNullOrBlank() && !password.isNullOrBlank() ->
                loginByPassword(loginId.trim(), password)
            else -> Mono.error(ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "로그인: (loginId + password) 또는 token을 입력해 주세요."))
        }
    }

    private fun loginByToken(token: String): Mono<LoginResult> {
        return memberRepository.findByToken(token)
            .switchIfEmpty(Mono.error(ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED, "유효하지 않은 토큰입니다.")))
            .map { LoginResult(userId = it.token, token = it.token, displayName = it.displayName) }
    }

    private fun loginByPassword(loginId: String, password: String): Mono<LoginResult> {
        return memberRepository.findByLoginId(loginId)
            .switchIfEmpty(Mono.error(ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 올바르지 않습니다.")))
            .filter { passwordEncoder.matches(password, it.passwordHash) }
            .switchIfEmpty(Mono.error(ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 올바르지 않습니다.")))
            .map { LoginResult(userId = it.token, token = it.token, displayName = it.displayName) }
    }

    data class LoginResult(
        val userId: String,
        val token: String,
        val displayName: String? = null
    )
}
