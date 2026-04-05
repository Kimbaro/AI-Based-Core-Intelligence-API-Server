package com.cantamony.aicoreintelligenceapi.service.search

import com.cantamony.aicoreintelligenceapi.config.SearchProperties

/**
 * 검색 쿼리 로그용(민감정보 제외, 길이 제한).
 */
internal fun truncateForLog(query: String, maxLen: Int = 120): String {
    val t = query.trim().replace("\n", " ").replace("\r", "")
    return if (t.length <= maxLen) t else t.take(maxLen) + "…"
}

/** 비밀키 전체는 로그 금지 — 길이·끝 4자만 */
internal fun secretFingerprint(value: String?): String {
    if (value.isNullOrBlank()) return "none"
    val t = value.trim()
    val tail = if (t.length >= 4) t.takeLast(4) else "****"
    return "len=${t.length} tail=…$tail"
}

/** cx·클라이언트 ID 등 상대적으로 덜 민감한 식별자(짧으면 그대로, 길면 중간 마스킹) */
internal fun semiPublicId(value: String?): String {
    if (value.isNullOrBlank()) return "none"
    val t = value.trim()
    return when {
        t.length <= 16 -> t
        else -> "${t.take(8)}…${t.takeLast(4)}"
    }
}

/**
 * 한 요청에 대해 Google / Naver / Kakao / Ollama Cloud Web / Wiki 에 **어떤 자격 경로(요청·서버·없음)** 가 쓰였는지,
 * 키 본문 없이 지문만 묶어서 남긴다.
 */
internal fun searchCredentialSummary(credentials: SearchCredentials, props: SearchProperties): String {
    val gKeyReq = !credentials.googleApiKey.isNullOrBlank()
    val gKeySrv = props.google.apiKey.isNotBlank()
    val gCxReq = !credentials.googleCx.isNullOrBlank()
    val gCxSrv = props.google.cx.isNotBlank()
    val gKeyEff = (credentials.googleApiKey?.takeIf { it.isNotBlank() } ?: props.google.apiKey).trim()
    val gCxEff = (credentials.googleCx?.takeIf { it.isNotBlank() } ?: props.google.cx).trim()
    val gKeyO = when {
        gKeyReq -> "REQUEST"
        gKeySrv -> "SERVER_CONFIG"
        else -> "NONE"
    }
    val gCxO = when {
        gCxReq -> "REQUEST"
        gCxSrv -> "SERVER_CONFIG"
        else -> "NONE"
    }

    val nIdReq = !credentials.naverClientId.isNullOrBlank()
    val nIdSrv = props.naver.clientId.isNotBlank()
    val nSecReq = !credentials.naverClientSecret.isNullOrBlank()
    val nSecSrv = props.naver.clientSecret.isNotBlank()
    val nIdEff = (credentials.naverClientId?.takeIf { it.isNotBlank() } ?: props.naver.clientId).trim()
    val nSecEff = (credentials.naverClientSecret?.takeIf { it.isNotBlank() } ?: props.naver.clientSecret).trim()
    val nIdO = when {
        nIdReq -> "REQUEST"
        nIdSrv -> "SERVER_CONFIG"
        else -> "NONE"
    }
    val nSecO = when {
        nSecReq -> "REQUEST"
        nSecSrv -> "SERVER_CONFIG"
        else -> "NONE"
    }
    val nKindEff = (credentials.naverKind?.takeIf { it.isNotBlank() } ?: props.naver.kind).trim()

    val kKeyReq = !credentials.kakaoRestApiKey.isNullOrBlank()
    val kKeySrv = props.kakao.restApiKey.isNotBlank()
    val kKeyEff = (credentials.kakaoRestApiKey?.takeIf { it.isNotBlank() } ?: props.kakao.restApiKey).trim()
    val kKeyO = when {
        kKeyReq -> "REQUEST"
        kKeySrv -> "SERVER_CONFIG"
        else -> "NONE"
    }

    val oc = props.ollamaCloudWeb
    val oKeyReq = !credentials.ollamaApiKey.isNullOrBlank()
    val oKeySrv = oc.apiKey.isNotBlank()
    val oKeyEff = (credentials.ollamaApiKey?.takeIf { it.isNotBlank() } ?: oc.apiKey).trim()
    val oKeyO = when {
        oKeyReq -> "REQUEST"
        oKeySrv -> "SERVER_CONFIG"
        else -> "NONE"
    }

    val wiki = props.ollamaWeb
    val wikiOn = wiki.enabled && wiki.useWikipediaAssist
    val wikiBase = wiki.wikipediaSiteBase.trimEnd('/')

    return buildString {
        append("Google[apiKeyOrigin=").append(gKeyO).append(",apiKey=").append(secretFingerprint(gKeyEff))
        append(",cxOrigin=").append(gCxO).append(",cx=").append(semiPublicId(gCxEff)).append("]")
        append(" Naver[clientIdOrigin=").append(nIdO).append(",clientId=").append(semiPublicId(nIdEff))
        append(",clientSecretOrigin=").append(nSecO).append(",clientSecret=").append(secretFingerprint(nSecEff))
        append(",kind=").append(nKindEff).append("]")
        append(" Kakao[restApiKeyOrigin=").append(kKeyO).append(",restApiKey=").append(secretFingerprint(kKeyEff))
        append(",enabled=").append(props.kakao.enabled).append("]")
        append(" OllamaCloudWeb[apiKeyOrigin=").append(oKeyO).append(",apiKey=").append(secretFingerprint(oKeyEff))
        append(",enabled=").append(oc.enabled).append(",baseUrl=").append(oc.baseUrl.trimEnd('/')).append("]")
        append(" Wiki[enabled=").append(wikiOn).append(",auth=public_api,siteBase=").append(wikiBase).append("]")
    }
}
