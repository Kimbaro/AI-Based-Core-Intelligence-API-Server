# 터널로 외부 접근 (api.cantamony.com)

Mac Mini 등에서 Cloudflare Tunnel 등으로 API를 외부에 노출할 때 참고합니다.

## 매핑

| 호스트 | 서비스 (내부) |
|--------|----------------|
| snowii.cantamony.com | http://192.168.0.68:5173 (프론트) |
| api.cantamony.com    | http://192.168.0.68:9000 (본 API) |

## 백엔드 설정 요약

- **server.address: 0.0.0.0**  
  터널/프록시가 192.168.0.68:9000으로 전달할 수 있도록 모든 인터페이스에서 수신합니다. (`application.yml`)

- **CORS**  
  `CorsConfig.kt`에서 `https://snowii.cantamony.com`, `https://*.cantamony.com` 오리진을 허용합니다.  
  프론트가 터널 도메인에서 API(api.cantamony.com)를 호출할 수 있습니다.

## 실행

```bash
./gradlew bootRun
```

터널이 `api.cantamony.com` → `http://192.168.0.68:9000`으로 연결되어 있으면,  
프론트(https://snowii.cantamony.com)에서 `https://api.cantamony.com/api/v1/...` 호출이 정상 동작합니다.
