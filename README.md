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
