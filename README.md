# PingBoard 1.0

운영 중인 서비스의 상태를 한 곳에서 확인하고, 연속된 실패를 장애 기록으로 묶어 복구까지 관리합니다. 운영자 계정 하나를 사용하는 소규모 운영실용입니다. 브라우저 화면과 API, 로컬 파일 DB가 하나의 Java 프로그램에서 동작합니다.

## 바로 실행

Java 21이 필요합니다. 배포 ZIP을 풀면 JAR와 시작 스크립트가 함께 있습니다. 소스에서 처음 실행하면 Gradle이 의존성을 받고 JAR를 빌드합니다.

- macOS와 Linux에서는 `bash start.sh`를 실행합니다.
- Windows PowerShell에서는 `.\Start-PingBoard.ps1`을 실행합니다.
- 직접 빌드하려면 `./gradlew clean test portableZip`을 실행합니다. 결과 파일은 `build/distributions/pingboard-1.0.0.zip`입니다.

시작 스크립트가 요청하면 이번 실행에 사용할 비밀번호를 입력하세요. 12자 이상, UTF-8 기준 최대 72바이트입니다. 기본 계정은 `operator`입니다. 비밀번호는 파일에 저장하지 않습니다. [로컬 운영 화면](http://localhost:8080/)에 로그인하고 **서비스 등록**에서 기본 제공되는 PingBoard 자체 상태 주소를 선택하세요. 첫 점검은 보통 몇 초 내에 시작합니다.

브라우저에서 로그아웃해도 프로그램은 계속 점검합니다. 종료할 때는 터미널에서 Ctrl+C를 누르세요. 같은 폴더에서 다시 실행하면 `runtime/data`에 저장된 서비스, 메모, 점검 이력을 불러옵니다. 새 배포 파일을 풀 때 이 폴더와 백업을 보존하세요.

## 점검 대상 등록

서버를 시작하기 전에 관리 권한이 있는 상태 확인 주소를 쉼표로 구분해 `PINGBOARD_TARGETS`에 설정하세요. 이 목록 전체가 교체됩니다. 기본값은 현재 서버의 `http://127.0.0.1:8080/actuator/health`입니다. 다음 예시는 같은 PC에서 두 번째 서비스를 이미 운영 중인 경우입니다.

```sh
export PINGBOARD_TARGETS='http://127.0.0.1:8080/actuator/health,http://127.0.0.1:8081/health'
bash start.sh
```

주소는 HTTP 또는 HTTPS여야 하며 인증 정보, 쿼리, URL 조각을 넣을 수 없습니다. 입력한 정확한 주소만 선택할 수 있습니다. 리디렉션은 따라가지 않습니다. 기존 DB에 있던 주소가 허용 목록에서 빠지면 점검을 중단하고 설정 필요 상태를 표시합니다. 주소를 변경하면 이전 상태는 분리되며 미해결 장애는 대상 변경으로 종료됩니다.

## 정비 후 점검 재개

1. 서비스 이름을 누르고 **정비 시간 정하기**에서 지금부터 멈출 시간(1~1,440분)을 입력한 뒤 **정비 시작**을 누르세요. 서버 시각으로 계산한 재개 시각이 목록에 표시됩니다. 브라우저를 닫아도 DB에 남습니다.
2. 정비 중에는 **재개 시각 변경**에서 새 시간을 지금부터 다시 셉니다. **점검 재개**는 즉시 확인하며 **자동 재개 취소 · 일시정지 유지**는 나중에 직접 재개할 때까지 기다립니다. 기존 **일시정지**에도 종료 시각이 없습니다.
3. 정비 종료 이후 작업자가 처음 확인할 때 점검합니다. 서버를 꺼 둔 경우 다음 실행으로 미뤄집니다. 점검하지 않은 구간은 비워 두고 진행 중인 장애는 유지합니다. 정상 응답을 받아야 복구됩니다.
4. 자동 점검 설정을 끄거나 허용 목록에서 주소가 사라지면 자동 재개할 수 없습니다. 다시 켜거나 주소를 허용하면 지난 예약도 실행됩니다. 점검 주소를 바꾸면 새 주소에 적용되지 않도록 재개 예약을 해제하고 일시정지를 유지합니다.

기존 DB에는 시작 시 종료 시각 열이 추가됩니다. 업그레이드 전 서버를 멈추고 DB를 백업하세요. API에서 정비를 시작하거나 다시 설정하려면 `POST /api/monitors/{id}/maintenance` 요청에 `{"minutes":30}`과 최신 `configurationChangedAt` 값을 담은 `X-Configuration-Revision` 헤더, 기존 로그인과 CSRF 토큰을 사용하세요. 설정 충돌 시 새로고침 후 다시 시도하세요.

## 운영자가 보는 지표

- 서비스마다 30~3,600초의 주기를 지정합니다. 작업자는 기본 5초 간격으로 기한이 된 항목을 확인합니다. 완료 시각부터 다음 주기를 계산하므로 응답이 느리거나 대상이 많으면 실제 간격이 더 길어질 수 있습니다. 한 DB에 한 인스턴스를 사용하세요.
- 화면은 기본 15초마다 갱신합니다. 최근 24시간 성공률은 기록한 HTTP 응답 중 200~299의 비율입니다. 연결 실패와 시간 초과도 분모에 들어갑니다. 한 칸은 한 시간이며, 기록이 없는 구간은 회색입니다. 서비스 가동 시간이나 SLA를 계산한 수치는 아닙니다.
- 첫 실패 시 장애가 열립니다. 담당 확인과 메모는 상태를 바꾸지 않습니다. 다음 정상 응답이 오면 자동으로 복구됩니다. 일시정지하면 현재 장애 집계에서 빠지지만 미해결 기록은 남습니다.
- 장애 상세의 **점검 이력 보기**에서 최초 실패부터 해당 장애를 종료한 정상 응답까지 25건씩 확인합니다. 일시정지 중에는 점검이 추가되지 않습니다. 대상 변경으로 끝난 장애에는 복구 표시가 붙지 않습니다. 이력을 넘기는 동안 작성하던 메모는 유지됩니다.
- 장애 탭에는 진행 중인 기록과 최근 30일에 종료된 최신 100건이 표시됩니다. CSV는 현재 검색과 필터를 적용한 전체 페이지를 내보냅니다. 화면 시간은 브라우저 기준, 파일은 UTC입니다. 인수인계 메모에 인증 정보나 민감한 데이터를 쓰지 마세요.
- 외부 알림은 기본적으로 꺼져 있습니다. 켜면 기본 3회 연속 실패 후 장애 알림을 보내며, 전송이 확인된 장애만 복구 알림을 보냅니다. 전송 실패 시 같은 상태가 이어지는 동안 다음 점검에서 재시도합니다. 복구 알림을 보내지 못한 채 새 장애가 시작되면 이전 복구 알림은 중단하고 새 장애의 알림 기준을 처음부터 적용합니다. 웹훅 응답이 유실되면 중복 전송될 수 있습니다.

## 접속과 데이터

| 설정 | 용도 |
| --- | --- |
| PORT / PINGBOARD_BIND | 기본 포트 8080, 기본 바인딩 127.0.0.1 |
| PINGBOARD_OPERATOR_USERNAME / PINGBOARD_OPERATOR_PASSWORD | 운영자 계정과 비밀번호 |
| PINGBOARD_ALERTS_ENABLED / PINGBOARD_ALERTS_PROVIDER | 알림 사용 여부와 DISCORD 또는 SLACK |
| PINGBOARD_ALERTS_WEBHOOK_URL / PINGBOARD_ALERTS_FAILURE_THRESHOLD | 전송 주소와 연속 실패 기준 |
| PINGBOARD_APP_BASE_URL | 알림에 표시할 운영 화면 주소 |
| SPRING_PROFILES_ACTIVE=postgres | PostgreSQL DB 사용 |
| SPRING_DATASOURCE_URL / SPRING_DATASOURCE_USERNAME / SPRING_DATASOURCE_PASSWORD | DB 연결 설정 |

환경 파일 예시는 Docker Compose용입니다. Java를 직접 시작할 때는 환경변수로 설정하세요. 외부 접근은 운영자 전용 사설망과 HTTPS를 구성한 후 허용하세요. 운영자 세션 및 HTTP Basic을 지원합니다. 상태 변경 API는 CSRF 토큰과 같은 세션 쿠키를 요구합니다. `GET /auth/csrf`에서 받은 header 이름과 token 값을 사용하세요. 로그인 직후 토큰을 다시 받습니다.

- `GET /api/desk/incidents/{id}/checks?after=0`은 해당 장애의 점검 응답을 발생 순서로 최대 25건 반환합니다. 다음 요청은 `nextAfter`를 `after`에 넣고, 값이 null이면 끝입니다. 운영자 로그인이 필요합니다.
- `GET /api/desk`에서 서비스별 점검 이력과 장애 목록, 허용 주소를 가져옵니다.
- `POST /api/monitors`와 `PATCH /api/monitors/{id}`로 설정을 관리합니다. 변경 전 configurationChangedAt을 X-Configuration-Revision에 보내면 다른 창의 수정을 덮어쓰지 않습니다.
- `GET /api/monitors/{id}/checks`는 최근 20건입니다. 같은 경로로 POST하면 즉시 점검합니다. 일시정지 중에는 거절합니다.
- `POST /api/desk/incidents/{id}/acknowledge`로 담당을 확인합니다. `PUT /api/desk/incidents/{id}/note`에 text와 기존 notedAt 값인 expectedTime을 전달합니다. 처음에는 null을 사용하세요. 충돌 시 409를 반환합니다.
- `/actuator/health`는 공개 상태 확인용입니다. 기본적으로 메트릭과 나머지 업무 데이터에는 인증이 필요합니다. 개발용 오류 발생 기능은 dev 프로필에만 있습니다.

## 별도 운영 환경

[기존 데이터 백업과 복원](docs/operations/backup-recovery.md)부터 확인하세요. PostgreSQL 프로필에서는 스키마가 시작 시 확장됩니다. 기존 DB는 먼저 백업하고 테스트 복원본으로 검증하세요. 점검 기록은 자동 삭제되지 않습니다. 운영자가 저장 기간과 용량을 정기적으로 확인하세요.

소스 저장소의 Docker Compose는 로컬에서 PostgreSQL과 Prometheus, Grafana, Loki 및 Promtail을 함께 확인할 때 사용합니다. `.env.example`을 `.env`로 복사하고 세 비밀번호를 서로 다른 값으로 지정한 뒤 `docker compose up -d --build`를 실행합니다. 기존 PostgreSQL 볼륨은 생성 당시 설정한 실제 비밀번호가 필요합니다. Compose의 메트릭은 로컬 Prometheus 수집을 위해 인증 없이 노출되며 호스트 포트는 루프백에만 연결됩니다. 이 구성을 공용 인터넷에 직접 노출하지 마세요. 종료 시 `docker compose down`을 사용합니다.

외부 웹훅, Sentry, Render와 전체 관측 스택은 운영자 환경에서 별도 검증이 필요합니다. 실제 배포 전에 기본 브랜치의 배포 워크플로와 환경변수, 접근 권한을 확인하세요.

## 변경 후 검증

- `./gradlew test portableZip`으로 서버 테스트와 실행 ZIP을 만듭니다. `CheckRunner`는 점검 결과와 장애 상태를 저장한 뒤 `CheckAlerts`에 전송을 맡깁니다. 전송 중 대상이 바뀌면 이전 대상의 전송 결과를 새 대상에 기록하지 않습니다.
- Node.js 22.12 이상에서 `node --test src/test/js/*.test.mjs`를 실행하면 추가 설치 없이 화면 상태 계산과 CSV 형식을 확인할 수 있습니다. `desk-data.js`는 새 응답이 올 때 상태와 표시 순서를 한 번 계산합니다. `desk-api.js`는 로그인 세션과 요청, `desk-time.js`는 시각 표시를 담당합니다.
