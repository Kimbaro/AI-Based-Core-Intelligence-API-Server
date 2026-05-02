package com.cantamony.aicoreintelligenceapi.controller.auth

import com.cantamony.aicoreintelligenceapi.service.auth.AuthService
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import reactor.core.publisher.Mono

@RestController
@RequestMapping("/api/v1/auth")
class AuthController(private val authService: AuthService) {

    private val log = LoggerFactory.getLogger(javaClass)

    data class RegisterRequest(
        val loginId: String,
        val password: String,
        val displayName: String? = null
    )

    data class LoginRequest(
        val loginId: String? = null,
        val password: String? = null,
        val token: String? = null
    )

    /** 회원가입. token(UUID)은 서버가 생성해 응답에 포함. */
    @PostMapping("/register")
    fun register(@RequestBody request: RegisterRequest): Mono<AuthService.LoginResult> {
        log.debug("POST /auth/register loginId={}", request.loginId)
        return authService.register(
            loginId = request.loginId,
            password = request.password,
            displayName = request.displayName
        )
    }

    /** 로그인: (loginId + password) 또는 token. 성공 시 userId(= token) 반환. */
    @PostMapping("/login")
    fun login(@RequestBody request: LoginRequest): Mono<AuthService.LoginResult> {
        log.debug("POST /auth/login loginId={} token={}", request.loginId, if (request.token != null) "***" else null)
        return authService.login(
            loginId = request.loginId,
            password = request.password,
            token = request.token
        )
    }
}
