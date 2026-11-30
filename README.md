# LostHub Backend

2026학년도 2학기 소프트웨어시스템설계 팀 프로젝트로 개발하는 교내 분실물 서비스 LostHub의 백엔드 서버입니다.

## 현재 상태

Spring 없이 Jetty로 동작하는 중앙 HTTP 서버 기반과 `GET /health` endpoint가 구현되어 있습니다. 서버는 JSON 응답과 공통 `404`, `405`, `500` 오류 응답을 제공합니다. MySQL JDBC 연결 풀은 HikariCP로 관리하며, 서버 시작 전에 Flyway 마이그레이션을 적용합니다.

채팅방 생성·재사용의 controller/service/JDBC 저장소와 `chat_rooms` 마이그레이션이 구현되어 있습니다. 게시글과 문의자 조합의 방은 한 개만 생성되며, 본인 게시글 문의와 완료·삭제된 게시글의 새 방 생성을 거부합니다. 기존 방은 완료·삭제 후에도 읽기 전용 상태로 반환합니다.

회원가입·로그인·로그아웃, 서버 세션, 텍스트 게시글 등록·목록·상세·검색·내 글·수정·완료·소프트 삭제를 연결했습니다. 실행 진입점에서 `SessionManager` 하나와 실제 회원 존재를 검사하는 `UserSessionResolver` 하나를 만들고 인증·게시글·채팅 서비스가 공유합니다. 클라이언트는 단일 `Authorization: Bearer <sessionId>`를 보내며 JWT나 사용자 ID를 인증값으로 사용하지 않습니다. 테스트용 인증 우회 옵션은 없습니다.

참여 채팅방 목록과 기존 메시지의 커서 페이지 조회도 구현되어 있습니다. 목록은 방 생성 ID 내림차순으로 마지막 메시지와 함께 반환하며, 메시지는 ID 내림차순으로 반환합니다. 작성자 또는 해당 방 문의자만 조회할 수 있고, 완료·삭제된 게시글의 기록도 읽기 전용으로 조회할 수 있습니다. 메시지가 없는 방과 빈 목록도 정상 결과입니다. 두 조회 모두 최대 100개로 제한됩니다.

채팅 WebSocket과 메시지 전송·저장 서비스도 구현되어 있습니다. 방 참여자만 연결하며 전송 시 세션·참여 권한·게시글 상태를 다시 검사합니다. 메시지 커밋 후에만 같은 방의 연결로 전달하고, 요청 ID를 이용해 재시도 중복 저장을 방지합니다. WebSocket도 같은 실제 로그인 세션을 검증합니다.

실시간 전달은 단일 서버 인스턴스의 연결만 대상으로 합니다. 여러 인스턴스 간 전파와 읽음·오프라인 전달 상태는 아직 구현되지 않았습니다. 상대방이 접속하지 않아도 메시지는 DB에 저장하며, 재접속 복구 조회는 마지막 복구 ID 이후의 메시지를 오름차순으로 제공합니다. 기존 최신순 과거 내역 조회도 유지합니다. 조회는 읽음·전달 상태를 변경하지 않습니다.

클라이언트는 WebSocket 연결을 먼저 완료하고 수신 메시지를 보관하면서, 마지막으로 HTTP 복구를 완료한 커서 이후를 끝까지 페이지 조회해야 합니다. 복구한 메시지와 실시간 메시지는 방별 메시지 ID로 중복 제거·정렬합니다. 페이지 전체를 안전하게 보관한 뒤 응답의 복구 커서를 저장하며 빈 페이지에서는 커서를 유지합니다. 마지막 페이지에 도달했어도 이후 새 메시지가 저장될 수 있으므로 연결 재수립 때 같은 방식으로 복구합니다. 연결이 유지되어도 전달 누락에 대비하려면 주기적 복구 조회를 할 수 있습니다.

WebSocket 수신 순서는 메시지 ID 순서와 다를 수 있으므로, 실시간 수신 ID의 최댓값으로 복구 커서를 덮어쓰면 안 됩니다. 방별로 HTTP 복구 조회를 직렬화하고 응답 커서만 전진시켜야 합니다. 초기 복구 기준을 모르면 0부터 조회합니다. 모든 메시지 저장 경로는 현재 서비스처럼 게시글·방 잠금을 커밋까지 유지해야 하며, 우회 DB 쓰기는 복구 커서의 누락 방지 전제를 깨뜨릴 수 있습니다. 이 저장소는 백엔드만 제공하므로 클라이언트의 병합·커서 보관 구현은 별도입니다.

WebSocket은 Authorization Bearer 헤더로 인증하며 URL 쿼리로 세션을 받지 않습니다. 텍스트 JSON만 허용하고 메시지 본문은 최대 4,000 유니코드 코드 포인트, 입력 프레임의 누적 메시지는 최대 32 KiB로 제한합니다. 너무 느린 수신자나 작업 큐 초과 연결은 종료합니다. 연결별 대기 출력은 64개, 공통 작업 큐는 128개로 제한하며 유휴 연결은 5분 후 종료합니다. 실제 로그인 연동 시 세션 검증은 만료·로그아웃까지 확인해야 합니다.

## 게시글 이미지

게시글 이미지는 비공개 S3 호환 Bucket에 저장하고, DB에는 메타데이터와 업로드 상태를 저장합니다. 작성자만 ACTIVE·미삭제 게시글에 이미지를 한 장씩 추가할 수 있으며 게시글당 예약·정리 중인 이미지까지 최대 3개입니다. 로그인 사용자는 미삭제 게시글의 목록과 이미지 바이트를 조회할 수 있고 완료 게시글도 조회 가능합니다. 삭제 게시글은 404이며 저장된 이미지는 보존합니다. 이미지 API도 로그인·채팅과 동일한 실제 세션 검증기를 사용합니다.

확장자 JPG·JPEG·PNG, Content-Type 및 실제 디코딩 형식을 함께 검사합니다. 원본과 재인코딩 결과는 각각 5 MiB(5,242,880바이트) 이하여야 하며 한 변 8,192px·전체 1,600만 화소로 제한합니다. 메타데이터·후행 데이터를 제거해 재인코딩하므로 저장 크기는 원본과 다를 수 있습니다. HTTP 업로드는 인스턴스당 한 건만 본문 읽기·디코딩·저장을 처리하고 나머지는 503으로 재시도를 요청합니다. 대형 이미지에는 충분한 JVM 힙(최소 256 MiB 권장)과 인스턴스 메모리를 확보해야 합니다.

내부 객체 키와 자격증명은 응답에 포함하지 않습니다. 이미지 조회는 인증된 서버 경로로 중계하며 URL만으로 공개 접근할 수 없습니다. 브라우저 클라이언트도 Bearer 헤더로 바이너리를 요청해야 합니다. 원시 이미지 본문 업로드를 사용하며 multipart·직접 Bucket 업로드는 지원하지 않습니다.

작성자는 ACTIVE·미삭제 게시글의 기존 이미지 한 장을 개별 삭제할 수 있습니다. 삭제 의도를 DELETING으로 먼저 커밋하면 목록과 신규 바이너리 조회에서 즉시 제외합니다. 객체와 메타데이터 정리가 끝나면 본문 없는 204, Bucket 또는 후속 DB 정리 실패로 재시도가 필요하면 202와 `{"status":"DELETING"}`을 반환합니다. 이미 정리된 이미지의 반복 삭제는 404이고, 정리 대기 이미지는 같은 요청으로 재시도할 수 있습니다. 정리 완료 전에는 수량 슬롯을 계속 점유하므로 3장이 차 있었다면 교체 업로드가 일시적으로 거절될 수 있습니다. FE는 화면에서만 이미지를 지우지 말고 삭제 요청 성공을 확인한 후 목록을 갱신해야 하며, 204 응답을 JSON으로 파싱하면 안 됩니다. 이미지 개별 삭제는 되돌릴 수 없고 게시글 수정 저장과 별도 작업이므로 수정 화면의 취소 버튼으로 복구되지 않습니다. 수정 확정 전에는 FE에서 삭제 대상을 보관했다가 확정 시 요청하는 방식으로 처리해야 합니다. 이미 전송을 시작한 바이너리 응답을 취소하는 기능은 아닙니다.

완료·소프트 삭제 게시글의 이미지 개별 변경은 거절합니다. 게시글 자체를 소프트 삭제할 때 READY 이미지와 채팅을 보존하는 규칙은 유지하며, 사용자 개별 삭제가 이미 승인된 DELETING 이미지만 이후 게시글 상태와 무관하게 정리합니다. PENDING 업로드를 취소하는 API나 이미지 일괄 교체 API는 제공하지 않습니다.

V4 마이그레이션은 PENDING·READY·DELETING 메타데이터와 게시글별 슬롯 UNIQUE 제약을 생성하며 users/posts 테이블이 없어도 적용됩니다. 게시글 외래키는 해당 담당 테이블 확정 후 별도 마이그레이션으로 추가해야 합니다. 기존 V4는 유지하고 이번 회원·게시글 스키마를 V5로 추가합니다. 예약을 먼저 커밋하고 최종 저장 시 게시글·이미지 행을 잠근 동안 최대 30초 제한의 S3 쓰기를 수행하므로 완료·삭제 작업이 잠시 대기할 수 있습니다. 모든 게시글 변경 경로도 동일 게시글 행을 갱신하는 트랜잭션이어야 합니다.

저장 실패 시 객체를 삭제하고, 삭제 실패나 프로세스 종료로 남은 예약은 DB 상태를 바탕으로 재시도합니다. 서버 시작 및 1분 간격으로 최대 30건씩 정리하며 PENDING은 15분 경과 후 정리합니다. READY는 정리 대상이 아닙니다. 저장소·DB 장애 중에는 예약이 슬롯을 차지할 수 있습니다. 최종 커밋 응답이 유실됐으면 정상 저장된 이미지가 있을 수 있으므로 재업로드 전에 목록을 확인해야 합니다. 기본 테스트는 메모리 저장소·로컬 S3 대역·H2를 사용합니다. 실제 인프라 검증은 아래 선택 실행 작업으로 분리하며, 운영 MySQL에 접속하지 않습니다.

## 기술 기준

- Java 17
- Gradle Wrapper 및 Groovy DSL
- Spring과 Spring Boot를 사용하지 않는 순수 Java 서버 구조
- JUnit 5
- 영속 데이터 저장을 위한 MySQL
- 게시글 이미지 저장을 위한 Railway Bucket
- 배포를 위한 Railway Railpack

Docker, Dockerfile 및 Docker Compose는 사용하지 않습니다.

## 로컬 실행

JDK 17과 접근 가능한 MySQL이 설치된 환경에서 다음 데이터베이스 환경변수를 먼저 설정한 뒤 Fat JAR를 빌드하고 실행합니다.

```powershell
$env:MYSQLHOST = "localhost"
$env:MYSQLPORT = "3306"
$env:MYSQLDATABASE = "losthub"
$env:MYSQLUSER = "losthub"
$env:MYSQLPASSWORD = "로컬-데이터베이스-비밀번호"
```

```powershell
.\gradlew.bat fatJar
java -jar build\libs\losthub-be-all.jar
```

서버는 기본적으로 `0.0.0.0:8080`에서 요청을 수신합니다. 다른 포트를 사용하려면 실행 전에 `PORT` 환경변수를 설정합니다.

```powershell
$env:PORT = "8081"
java -jar build\libs\losthub-be-all.jar
```

`PORT`와 `MYSQLPORT`는 `1`부터 `65535`까지의 정수여야 합니다. MySQL 연결 또는 Flyway 마이그레이션에 실패하면 HTTP 서버가 시작되지 않습니다. 실행 후 다음 명령으로 상태를 확인할 수 있습니다.

```powershell
Invoke-RestMethod http://localhost:8081/health
```

정상 응답은 HTTP `200`과 다음 JSON입니다.

```json
{"status":"UP"}
```

## 검증

Windows에서 전체 백엔드 검증 작업을 실행합니다.

```powershell
.\gradlew.bat verifyLostHubBe
```

Linux 또는 Railway에서는 다음 명령을 사용합니다.

```bash
./gradlew verifyLostHubBe
```

이 작업은 테스트를 실행하고 Javadoc을 생성한 뒤 런타임 의존성을 포함한 Fat JAR를 빌드합니다.

각 작업은 별도로 실행할 수도 있습니다.

```powershell
.\gradlew.bat test
.\gradlew.bat javadoc
.\gradlew.bat fatJar
```

생성된 Javadoc은 `build/docs/javadoc`에 저장됩니다.

### 실제 MySQL·Bucket 선택 검증

`test`와 `verifyLostHubBe`, 기본 CI에서는 실제 인프라 테스트를 제외합니다. 다음 작업은 명시적으로 실행할 때마다 다시 검증합니다. 로그인 구현 없이 테스트 전용 게시글·세션 fixture로 서비스와 저장소를 검증하므로 실제 로그인 연동 검증을 대신하지 않습니다.

MySQL 검증에는 로컬 `mysqld.exe`가 필요합니다. 현재 검증 환경은 MySQL 9.6이며, Windows의 `--no-monitor` 옵션을 사용합니다.

```powershell
$env:LOSTHUB_TEST_MYSQLD = "C:\Program Files\MySQL\MySQL Server 9.6\bin\mysqld.exe"
.\gradlew.bat mysqlIntegrationTest
```

기존 MySQL 서비스 대신 `127.0.0.1`의 임의 포트와 `build/integration/losthub-mysql-*` 임시 데이터 디렉터리로 독립 인스턴스를 시작합니다. 임시 비밀번호와 테스트별 스키마를 사용하고, 종료 시 자신이 시작한 프로세스와 임시 데이터를 정리합니다. 원격 DB 주소는 받지 않습니다. V1~V5 마이그레이션, 채팅방 중복 생성, 메시지 재시도·복구, 완료 처리와 메시지 저장 간 잠금, 이미지 동시 업로드 슬롯·DB 제약을 검증합니다. MySQL·Bucket 테스트는 V5가 생성한 `users`·`posts`에 외래키 순서와 필수 컬럼을 지켜 테스트 데이터를 넣으며, 임시 테이블을 별도로 만들지 않습니다. 세션은 테스트 전용 fixture이고 회원의 테스트용 해시값은 로그인에 사용하지 않습니다. 실패 후 임시 데이터가 남으면 해당 테스트 프로세스가 종료되었는지 확인한 뒤 그 디렉터리만 정리합니다.

Bucket 검증도 위의 독립 MySQL을 사용합니다. Railway Credentials의 `AWS_ENDPOINT_URL`, `AWS_DEFAULT_REGION`, `AWS_S3_BUCKET_NAME`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`를 실행 프로세스의 환경변수로 준비합니다. 필요한 Bucket에만 `AWS_S3_URL_STYLE=path`를 지정합니다. 실제 키를 명령어 기록·로그·파일·Git에 남기지 마세요.

```powershell
$env:LOSTHUB_TEST_BUCKET_WRITE = "YES"
try {
    .\gradlew.bat bucketIntegrationTest
} finally {
    Remove-Item Env:LOSTHUB_TEST_BUCKET_WRITE -ErrorAction SilentlyContinue
    'AWS_ENDPOINT_URL','AWS_DEFAULT_REGION','AWS_S3_BUCKET_NAME',
    'AWS_ACCESS_KEY_ID','AWS_SECRET_ACCESS_KEY','AWS_S3_URL_STYLE' |
        ForEach-Object { Remove-Item "Env:$_" -ErrorAction SilentlyContinue }
}
```

이 작업은 실제 Bucket에 요청을 보내므로 소량의 저장·전송 비용이 발생할 수 있습니다. 매 실행의 `integration-tests/losthub-<UUID>/` 아래에 자신이 만든 객체만 기록합니다. PNG/JPEG 업로드·조회와 업로드 직후 장애의 보상 삭제를 검증하고, `finally`에서 기록한 객체만 삭제한 뒤 HEAD 응답이 `404`인지 확인합니다. 기존 이미지는 조회·삭제하지 않습니다. 프로세스를 강제 종료하거나 네트워크 장애가 나면 정리가 보장되지 않으므로 해당 실행의 테스트 객체 잔존 여부를 확인해야 합니다.

2026-11-29 V5 반영 후 재검증 결과: 기본 테스트 101개, 독립 MySQL 9.6 테스트 3개, 실제 Railway Bucket 테스트 1개가 모두 통과했습니다. 테스트 객체 3개의 삭제 후 `404` 응답과 임시 MySQL 데이터 정리도 확인했습니다. 기본 테스트에는 실제 로그인 세션을 사용하는 HTTP/WebSocket 연동 검사가 포함되지만, 실제 Railway 배포 환경에서의 종단 간 검증은 별도로 필요합니다.

## 데이터베이스 마이그레이션

운영 스키마 변경 SQL은 `src/main/resources/db/migration`에 추가합니다. 파일명은 Flyway 규칙에 따라 `V<버전>__<설명>.sql` 형식을 사용하며, 이미 적용된 마이그레이션 파일은 수정하지 않고 다음 버전 파일을 추가합니다.

애플리케이션은 시작할 때 아직 적용되지 않은 마이그레이션을 순서대로 실행합니다. 기본 자동화 테스트는 H2 인메모리 데이터베이스를 사용하며, 선택 실행 MySQL 테스트도 독립 로컬 인스턴스만 사용합니다. 어떤 자동화 테스트도 Railway MySQL에 접속하지 않습니다.

`V1__create_chat_rooms.sql`은 채팅방 테이블과 `(post_id, inquirer_id)` UNIQUE 제약을 생성합니다. `users`·`posts` 테이블을 생성하지 않으며, 해당 테이블이 없더라도 이 마이그레이션 자체는 적용 가능합니다. 두 테이블이 준비된 뒤 별도 버전 마이그레이션으로 외래키를 추가해야 합니다. 기존 V1·V2·V3·V4는 수정하지 않습니다. 이번 인증·게시글 구현은 V5를 사용하므로 다음 변경 전 팀에서 버전 번호를 조율해야 합니다.

게시글 조회는 합의한 `posts.id`, `posts.author_id`, `posts.status`, `posts.deleted_at`을 사용합니다. ID는 signed `BIGINT`와 Java `long`, 상태는 `ACTIVE`·`COMPLETED`, `deleted_at IS NULL`은 정상 게시글입니다. 게시글 상태 조회와 방 생성은 같은 트랜잭션에서 게시글 행을 잠근 채 실행합니다. 완료·삭제 갱신도 같은 게시글 행을 갱신하는 트랜잭션으로 수행해야 합니다.

`UserSessionResolver`는 서버 세션의 존재·만료·로그아웃 여부와 사용자 유효성을 검증하는 `SessionResolver` 구현입니다. 클라이언트가 보낸 사용자 ID를 인증 결과로 사용해서는 안 됩니다. 기본 테스트는 운영 마이그레이션을 H2에 적용하고 테스트 전용 게시글 및 세션 fixture를 사용합니다. MySQL 고유의 잠금 동작은 `mysqlIntegrationTest`에서 독립 로컬 DB로 검증합니다.

`V2__create_chat_messages.sql`은 메시지 테이블, 방별 ID 조회 인덱스, 채팅방 문의자 조회 인덱스를 추가합니다. 메시지는 채팅방 외래키로 연결하며, 발신자 사용자 외래키는 `users` 준비 후 별도 마이그레이션으로 추가해야 합니다. 메시지 본문은 빈 문자열·스페이스만 있는 값을 거부하고 최대 4,000자로 제한하며 생성 시각과 ID는 DB에서 생성합니다. 마지막 메시지는 가장 큰 메시지 ID를 기준으로 조회합니다. ID는 생성 순서 기준이며 트랜잭션 커밋 순서나 실시간 전달 순서를 보장하지 않습니다.

생성·조회 서비스는 동일한 `SessionResolver`를 사용합니다. 실행 진입점에서 만든 동일한 실제 인증 resolver를 연결합니다. 조회 테스트도 운영 DB 대신 H2와 테스트 전용 게시글·세션·메시지를 사용합니다.

`V3__add_message_request_id.sql`은 기존 메시지를 보존하면서 재시도 키를 추가합니다. 방·발신자·요청 ID 조합은 유일하며 요청 ID의 대소문자를 구분합니다. 같은 내용의 재시도는 기존 메시지를 반환하고 다른 내용은 거부합니다. 완료·삭제 이후에도 기존 요청의 재확인은 가능하지만 새 메시지는 저장하지 않습니다. 기존 V3는 그대로 유지하며, 회원·게시글은 이미지 V4와 충돌을 피하기 위해 V5를 사용합니다.

## Railway 배포

이미지 저장소에는 다음 참조 변수를 연결합니다. `Images`는 프로젝트의 실제 Bucket 표시 이름으로 바꿉니다. 로컬 자격증명 파일이나 실제 키를 Git에 올리지 않습니다.

```text
AWS_ENDPOINT_URL=${{Images.ENDPOINT}}
AWS_DEFAULT_REGION=${{Images.REGION}}
AWS_S3_BUCKET_NAME=${{Images.BUCKET}}
AWS_ACCESS_KEY_ID=${{Images.ACCESS_KEY_ID}}
AWS_SECRET_ACCESS_KEY=${{Images.SECRET_ACCESS_KEY}}
```

Endpoint는 HTTPS 기본 주소만 허용하며 scheme이 없으면 `https://`를 붙입니다. URL 쿼리·사용자 정보·경로는 받지 않습니다. 신규 Railway Bucket용 virtual-hosted 방식을 기본으로 사용하며 Credentials에서 path-style이 필요한 것으로 확인된 Bucket만 `AWS_S3_URL_STYLE=path`를 설정합니다. 이 값의 기본은 `virtual`입니다. AWS 변수 5개가 모두 없으면 이미지 저장 기능만 비활성화하고 인증 후 업로드는 503으로 거부합니다. 일부만 있거나 형식이 잘못되면 서버 시작을 거부합니다. 시작 시 실제 Bucket 쓰기를 수행하지는 않습니다.

SDK는 명시적 자격증명만 사용하며 API 호출 최대 30초, 시도당 15초, 연결 3초·소켓 10초 제한을 적용합니다. 검증된 byte[]를 고정 길이로 전송하고 S3 호환성을 위해 aws-chunked 전송 및 선택적 체크섬은 사용하지 않습니다. Jetty는 진행 중인 이미지 요청 종료를 최대 40초 기다리며 정리 작업·S3 클라이언트·DB 순으로 자원을 종료합니다.

서버 진입점과 `GET /health` endpoint가 준비되어 있습니다. Railway 서비스에는 다음 값을 설정합니다.

- 빌더: Railpack
- JDK 환경변수: `RAILPACK_JDK_VERSION=17`
- Build Command: `./gradlew fatJar`
- Wait for CI: 활성화
- Health Check 경로: `/health`
- 실행 명령: `java -jar build/libs/losthub-be-all.jar`

서버는 `0.0.0.0`에서 요청을 수신하고 Railway의 `PORT` 환경변수에서 포트 번호를 읽어야 합니다.

백엔드 서비스에는 MySQL 서비스의 다음 변수를 Railway 참조 변수로 연결해야 합니다. 실제 비밀번호 값을 백엔드 서비스에 직접 복사하지 않습니다.

- `MYSQLHOST=${{MySQL.MYSQLHOST}}`
- `MYSQLPORT=${{MySQL.MYSQLPORT}}`
- `MYSQLDATABASE=${{MySQL.MYSQLDATABASE}}`
- `MYSQLUSER=${{MySQL.MYSQLUSER}}`
- `MYSQLPASSWORD=${{MySQL.MYSQLPASSWORD}}`

MySQL은 Railway 사설 네트워크를 통해 접근하므로 외부 Public Access를 열 필요가 없습니다.

## 문서 작성 규칙

`README.md`와 과제 API Manual에 사용하는 Javadoc 설명은 한글로 작성합니다. 그 밖의 저장소 Markdown 파일은 영어로 작성합니다. 외부 HTTP 및 WebSocket API 문서는 이 저장소에서 관리하지 않습니다.

## 인증·게시글 통합 구현

루트 패키지는 기존 서버와 같은 `io.github.junheego.losthub`입니다. 별도의 `MySqlConnectionManager`, `BackendModule`, `AppException`은 추가하지 않습니다. 기존 `Database`의 HikariCP `DataSource`를 서비스에 전달하고 서비스가 연결과 트랜잭션을 소유합니다. Repository는 전달된 `Connection`으로 SQL만 수행합니다. 설정은 기존 `MYSQLHOST`, `MYSQLPORT`, `MYSQLDATABASE`, `MYSQLUSER`, `MYSQLPASSWORD`를 그대로 사용합니다. 예전 예제의 `DB_URL`·`DB_USERNAME`·`DB_PASSWORD`는 사용하지 않습니다.

`V5__create_users_and_posts.sql`이 `users.id`, `posts.id`, `posts.author_id`를 생성합니다. ID는 signed BIGINT AUTO_INCREMENT와 Java long입니다. username UNIQUE로 중복 가입 경쟁을 차단하고 posts.author_id에 외래키를 둡니다. 상태는 ACTIVE·COMPLETED, 삭제는 nullable deleted_at입니다. 갱신 시 version 조건으로 이전 스냅샷이 최신 상태를 덮어쓰지 않게 합니다. 버전 번호는 클라이언트에 노출하지 않습니다.

신규 DB와 V4까지 적용된 DB 모두 V5로 업그레이드하는 테스트를 포함합니다. 기존 chat_rooms와 chat_messages 데이터는 삭제하지 않습니다. 과거 테스트·개발용 채팅이 새 users·posts를 참조하지 않을 수 있으므로 채팅·이미지 외래키는 V5에서 강제로 추가하지 않습니다. 기존 데이터의 참조 무결성을 먼저 점검하고 팀에서 정한 새 버전으로 post_id·inquirer_id·sender_id 외래키를 추가해야 합니다. 이미 수동으로 users/posts를 만들었다면 V5를 바로 실행하지 말고 기존 스키마와 Flyway 이력을 먼저 비교해야 합니다.

서버 세션은 메모리에만 존재하고 유효 기간은 2시간 고정입니다. 재시작 시 재로그인이 필요하며 다중 서버 세션 공유는 구현하지 않았습니다. 원문 비밀번호는 저장하지 않고 PBKDF2-HMAC-SHA256으로 해시합니다. 회원 내부 객체와 해시는 응답으로 보내지 않습니다.

생성 요청에서 eventDate가 생략되면 서울 기준 오늘, 명시적 null 또는 빈 문자열이면 미입력입니다. 수정은 PUT 전체 교체이며 생략 날짜는 미입력으로 처리합니다. JSON 날짜는 YYYY-MM-DD, createdAt은 UTC ISO-8601 문자열입니다. 유형 생략은 등록 시 FOUND, 수정 시 기존 유형 유지이며 다른 유형으로 변경은 거부합니다. 카테고리·장소 공란은 미지정입니다. 물품명 200자, 카테고리·장소 각 100자, 특징 2000자, 설명 10000자가 최대입니다. 요청 본문은 64KiB로 제한하며 중복 JSON 키·알 수 없는 필드는 400으로 거부합니다.

게시글 JSON은 텍스트 등록·수정용이며 imageUrls는 아직 빈 배열입니다. 사진 입력은 미지원 JSON 필드로 거부합니다. 이미지는 기존 별도 이미지 업로드·목록·바이너리 조회 경로를 사용하며, 이번 통합에서 동일한 실제 로그인 세션으로 연결했습니다. 기존 WebSocket 전송·복구 기능은 같은 세션으로 연결했습니다. 기존 채팅 생성·재사용·내역 조회는 실제 회원 인증으로 통합 테스트합니다. 완료·삭제 후 기존 방은 읽기 전용으로 남고 새 방은 거부합니다.

오류는 기존 {"code":"…","message":"…"} 형식입니다. 신규 중복 아이디 USERNAME_ALREADY_EXISTS(409), 작성자 권한 POST_ACCESS_DENIED(403), 동시 갱신 POST_CONFLICT(409)를 추가했습니다. DB 오류는 기존 일반 500 응답으로 숨깁니다. 프론트엔드는 HTTP 상태와 code를 기준으로 처리해야 합니다.

실제 운영 MySQL의 잠금·타임존 설정, Railway 배포, 이미지 저장은 별도 통합 검증이 필요합니다. 서버와 DB의 시각 정책은 팀에서 UTC로 통일하는 것이 좋습니다. 이번 회원·게시글 JDBC timestamp 읽기·쓰기는 UTC Calendar를 명시하며 분실·습득 날짜의 기본값만 서울 기준으로 계산합니다.

이번 통합은 원본 저장소 main의 `4611d4a` 기준입니다. 기존 V1~V4와 채팅·WebSocket·오프라인 복구·이미지 구현을 유지하고, 회원·게시글 스키마는 V5로 추가합니다. 실제 운영 MySQL과 Railway Bucket 검증은 별도로 필요합니다.

게시글 등록·수정·상세·검색·내 글 응답에 작성자 표시용 `authorUsername`을 제공합니다. 이는 조회자의 아이디가 아니라 `authorId`에 해당하는 회원의 정규화된 로그인 아이디입니다. 작성자 권한 검사는 기존 숫자 ID 기준을 유지합니다. 기존 `users.username`을 조회하므로 DB 컬럼이나 마이그레이션은 추가하지 않습니다. 프론트엔드 작성자 표시는 응답의 `authorUsername`을 사용해야 합니다.
