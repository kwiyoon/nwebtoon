# nwebtoon

## 실행 방법

필요 환경: Docker, Docker Compose

```bash
cp .env.example .env   # 비밀번호 값 수정
docker compose up -d --build
```

- API 문서: http://localhost:8080/swagger-ui/index.html
- 헬스 체크: http://localhost:8080/actuator/health
- 메트릭: http://localhost:8080/actuator/prometheus

### 로컬 빌드·테스트

테스트는 Testcontainers로 MySQL을 띄우므로 Docker가 실행 중이어야 한다.
JDK 25가 없으면 Gradle이 자동으로 내려받는다.

```bash
./gradlew build
```

## 사용자 식별

- 로그인은 구현하지 않고, 모든 API 요청은 `X-User-Id` 헤더로 사용자를 식별한다. 없거나 양의 정수가 아니면 400.
- 이 헤더는 클라이언트가 임의로 바꿀 수 있다. 실제 서비스라면 앞단 게이트웨이가 인증을 마친 뒤 이 헤더를 넣고, 클라이언트가 보낸 같은 이름의 헤더는 지워야 한다.

