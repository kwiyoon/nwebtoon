# 모니터링

부하 테스트 중 Grafana 대시보드 한 장으로 사용자 체감, 앱 내부, MySQL, 업무 지표를 본다.

## 켜고 끄기

```
docker compose up -d mysql app          # 앱과 DB (알림 스케줄러를 끄려면 NWEBTOON_NOTIFICATION_SCHEDULER_ENABLED=false 를 앞에 붙인다)
docker compose --profile monitoring up -d
docker compose --profile monitoring stop prometheus grafana mysqld-exporter
```

## 주소

| 대상 | 주소 |
| --- | --- |
| Grafana (로그인 없음, 로컬 전용) | http://127.0.0.1:3000 → 대시보드 "nwebtoon 부하 테스트" |
| Prometheus | http://127.0.0.1:9090 |

## k6 측정값 보내기

k6가 Prometheus의 쓰기 입구로 측정값을 밀어 넣는다. 호스트에서 k6를 돌리면 아래처럼 실행한다.

```
K6_PROMETHEUS_RW_SERVER_URL=http://127.0.0.1:9090/api/v1/write \
K6_PROMETHEUS_RW_TREND_STATS="p(95),p(99),avg" \
k6 run -o experimental-prometheus-rw script.js
```

컨테이너 안에서 k6를 돌리면 주소는 `http://prometheus:9090/api/v1/write` 이다.
`K6_PROMETHEUS_RW_TREND_STATS` 를 주면 응답시간이 `k6_http_req_duration_p95`, `_p99`, `_avg` 로 올라가고 대시보드가 이를 읽는다.

## 주의

- 앱, DB, 모니터링이 한 대의 머신에서 같이 돈다. 모니터링 컨테이너는 CPU와 메모리 한도를 작게 잡았지만 측정값에 약간 영향을 줄 수 있다.
- MySQL 지표는 root 계정(.env의 MYSQL_ROOT_PASSWORD)으로 읽는다. 로컬 측정 전용이다.
- 알림 발송 지연 패널은 앱이 `notification.delivery.delay` 타이머를 기록해야 값이 생긴다.
