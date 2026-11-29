# LostHub Backend

2026학년도 2학기 소프트웨어시스템설계 팀 프로젝트로 개발하는 교내 분실물 서비스 LostHub의 백엔드 서버입니다.

## 현재 상태

Spring 없이 Jetty로 동작하는 중앙 HTTP 서버 기반과 `GET /health` endpoint가 구현되어 있습니다. 서버는 JSON 응답과 공통 `404`, `405`, `500` 오류 응답을 제공합니다. MySQL JDBC 연결 풀은 HikariCP로 관리하며, 서버 시작 전에 Flyway 마이그레이션을 적용합니다.

도메인 테이블과 저장소 계층, 채팅 WebSocket, 오프라인 메시지 저장 및 Railway Bucket 이미지 저장 기능은 아직 구현되지 않았습니다.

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

## 데이터베이스 마이그레이션

운영 스키마 변경 SQL은 `src/main/resources/db/migration`에 추가합니다. 파일명은 Flyway 규칙에 따라 `V<버전>__<설명>.sql` 형식을 사용하며, 이미 적용된 마이그레이션 파일은 수정하지 않고 다음 버전 파일을 추가합니다.

애플리케이션은 시작할 때 아직 적용되지 않은 마이그레이션을 순서대로 실행합니다. 자동화 테스트는 Railway MySQL에 접속하지 않고 H2 인메모리 데이터베이스를 사용합니다.

## Railway 배포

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
