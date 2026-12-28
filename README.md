# 웹 무전기

브라우저끼리 직접 연결해(WebRTC) 실시간으로 말하고 듣는 무전기입니다. 말하는 쪽 브라우저가 녹음과 1차 받아쓰기(v1)를 하고, 서버가 나중에 Microsoft Foundry로 다시 받아써 교정합니다(v2). 두 버전은 무전 옆 `⋯` 메뉴의 "버전 비교"에서 봅니다.

- `shared`: 서버와 웹이 함께 쓰는 메시지 형식, 버전 비교
- `server`: Vaxcer 서버. 로그인, 발언권, 녹음 보관, AI 재처리, 알림
- `web`: Kotlin/JS(Compose HTML) 화면

## 로컬에서 실행

JDK 25와 Docker가 필요합니다. `JAVA_HOME`이 JDK 25를 가리켜야 합니다.

```sh
docker compose up -d db
ADMIN_LOGIN_ID=admin ADMIN_PASSWORD=바꿀-비밀번호 ./gradlew :server:run
./gradlew :web:jsBrowserDevelopmentRun --continuous   # 다른 터미널에서
```

Chrome으로 http://localhost:3000 을 엽니다. 테스트는 `./gradlew check`이고, DB가 떠 있어야 합니다.

## 배포

`main`에 푸시하면 바뀐 쪽만 배포합니다.

- **웹**: https://web-two-way-radio.vercel.app . Vercel GitHub 앱이 `vercel.json`대로 빌드해 배포합니다. 다른 브랜치에는 미리보기 주소가 생기지만, 서버가 `WEB_ORIGIN`만 받으므로 로그인은 되지 않습니다.
- **서버**: https://kimtaeeun.site/web-two-way-radio/server . GitHub Actions(`server.yml`)가 테스트를 통과하면 홈서버의 `~/Downloads/web-two-way-radio`에 올려 Docker로 띄웁니다. 도메인 연결은 [homeserver-setting](https://github.com/snowykte0426/homeserver-setting)의 nginx가 합니다.

웹의 HTTP 요청은 Vercel이 서버로 넘기고(`vercel.json`), WebSocket만 서버로 직접 갑니다. 그래서 웹 주소를 바꾸면 `WEB_ORIGIN`도 바꿔야 합니다.

서버는 한 대만 띄워야 합니다. 접속자와 발언권을 메모리에 두기 때문입니다.

### 서버 설정(.env) 바꾸기

`.env.example`을 채운 내용 전체가 `production` 환경의 비밀값 `SERVER_ENV`입니다. 배포할 때마다 서버의 `.env`를 이 값으로 바꿉니다.

```sh
gh secret set SERVER_ENV -e production < .env.production
gh workflow run server.yml
```

나머지 비밀값: `SERVER_HOST`, `SERVER_HOST_KEY`(known_hosts 한 줄), `SERVER_USER`, `SERVER_PASSWORD`

### 백업

녹음과 DB가 홈서버에만 있습니다. `web-two-way-radio_audio` 볼륨과 아래 결과를 다른 곳에 주기적으로 복사하세요.

```sh
docker exec web-two-way-radio-db pg_dump -U radio radio > radio.sql
```

## 알아 둘 점

- 중계 서버(TURN)가 없습니다. 직접 연결이 안 되는 네트워크에서는 실시간 대신 업로드된 녹음이 자동으로 재생됩니다.
- 1차 받아쓰기는 브라우저 기능이라, 브라우저에 따라 음성이 Google이나 Apple로 전송됩니다.
- iPhone에서는 v1을 만들지 않습니다. 녹음과 음성 인식이 마이크를 두고 충돌할 수 있어서입니다.
