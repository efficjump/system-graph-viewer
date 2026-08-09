**한국어** | [English](README.en.md)

# System Graph Viewer

> 브라우저의 TypeScript·JavaScript API 호출부터 Spring MVC·Spring Data JPA·MyBatis·SQL DDL·MariaDB까지 이어지는 경로를 복원하고, 각 관계의 소스 근거와 신뢰도를 함께 보여 주는 local-first 시스템 탐색기입니다.

System Graph Viewer(웹 UI: **Atlascope**)는 기존 애플리케이션을 실행하지 않고도 구조와 데이터 흐름을 탐색하게 해 주는 로컬 분석 도구입니다. API에서 서비스와 Mapper를 거쳐 SQL과 테이블로 이어지는 경로, 테이블 사이의 물리·논리 관계, 각 판단의 코드 근거와 분석 한계를 한 화면에서 확인할 수 있습니다.

- **흐름 중심 탐색**: 프런트엔드 호출 함수에서 HTTP endpoint, Controller, Service, Mapper, SQL, Table까지 순서대로 따라갑니다.
- **기능 중심 탐색**: route만 나열하지 않고 여러 요청 흐름을 사용자가 인식하는 기능 단위로 묶고, 연관 프런트엔드 함수·handler·service·data access·table을 자연어 검색으로 찾습니다.
- **문맥과 근거 중심 그래프**: 같은 메서드명도 선언 주체·시그니처·역할로 구분하고, 선언된 관계·정적 분석·SQL `JOIN` 추론과 파일·행 근거를 함께 표시합니다.
- **검색 중심 경로 복원**: 메서드나 클래스를 검색하면 직접 일치한 항목과 함께 upstream endpoint부터 downstream table까지 연결 경로를 확장합니다.
- **소스 기반 ERD**: 데이터베이스 연결이 없어도 JPA entity와 `CREATE TABLE`·`ALTER TABLE` DDL에서 테이블, 컬럼, PK, FK를 복원하고 repository·MyBatis 사용 근거와 결합합니다.
- **영속·증분 분석**: 로컬 스냅샷과 분석기별 결과를 보존하되 JVM에는 프로젝트별 최신 graph만 두고, content fingerprint가 바뀐 입력을 사용하는 분석기만 다시 실행합니다.
- **변경 리뷰**: 보존된 두 스냅샷의 노드·관계·테이블·흐름을 비교하고, 변경 필드와 영향받는 주변 구성 요소 및 전후 근거를 함께 확인합니다.
- **정책 기반 발견사항**: 분석기 진단, 순환 의존성, 과도한 fan-out, FK 없는 SQL join, runtime-only 관계를 등록형 규칙으로 평가하고 확인·해결·억제 판단, 메모와 선택적 만료 시각을 로컬에 보존합니다.
- **추론 관계 검토**: SQL join 등에서 추론한 관계를 근거와 함께 확인하고 확인됨·숨김·보류로 분류합니다. 숨김 판단은 원본 스냅샷을 바꾸지 않고 탐색 투영에 적용됩니다.
- **복구 가능한 분석 실행**: 새로고침이나 일시적인 연결 끊김 뒤에도 실행 ID로 진행 상태를 이어 보며, 취소해도 직전 스냅샷은 유지합니다.
- **로컬 운영 센터**: API·DB·로컬 AI·분석 큐 상태, 소스 최신성, 분석기 선택과 검증된 DB 재연결을 한 화면에서 다룹니다.
- **휴대 가능한 증거 파일**: 최신 스냅샷을 Markdown 보고서, JSON 또는 GraphML로 로컬 다운로드합니다.
- **런타임 근거 병합**: 로컬 관찰 배치를 정적 그래프에 합쳐 실제로 실행된 관계를 별도 근거로 표시합니다.
- **검토 인텔리전스**: 수집된 실행 근거와 정적 관계의 차이, 프로젝트 사이의 HTTP·메시지 계약, 필드에서 요청까지의 계보를 한곳에서 검토합니다.
- **검토 경로와 조사 저장**: 선택한 구성 요소의 `CODEOWNERS` 담당 후보와 가까운 테스트를 찾고, 검토 범위와 메모를 현재 브라우저에 저장해 이어갑니다.
- **로컬 우선 설계**: 소스, DB metadata, 분석 graph를 외부 서비스로 보내지 않으며 선택적으로 로컬 AI만 연결합니다.

현재 분석기는 TypeScript·JavaScript의 브라우저 HTTP 호출, Spring MVC Java AST, Spring Data JPA, MyBatis XML·어노테이션 SQL, SQL DDL, MariaDB metadata에 집중하지만 분석기 종류를 고정된 enum으로 묶지 않았습니다. 이후 jOOQ, PostgreSQL, Oracle, Kotlin, 배치, 메시징 분석기를 같은 계약으로 추가할 수 있는 구조입니다. 설치된 분석기가 해석하지 못하는 코드가 있으면 성공으로 꾸미지 않고 `미지원` 또는 `부분 완료`와 확장자별 파일 수로 표시합니다.

기본 진입 화면은 IDE 형태의 코드 워크스페이스입니다. 프로젝트 폴더를 lazy tree로 탐색하고 여러 소스 파일을 탭으로 열 수 있으며, 현재 파일과 분석 graph 근거를 제한된 context로 묶어 로컬 AI 모델에 바로 질문할 수 있습니다.

## 화면으로 먼저 보기

### 분석 범위와 상태를 한눈에

![Order Service Sample의 구성 요소, 관계, 데이터 테이블과 분석 완성도를 보여 주는 시스템 개요 화면](./docs/images/overview.jpg)

분석된 구성 요소와 관계, 데이터 테이블, coverage를 요약하고 대표 요청 흐름을 바로 그래프로 보여 줍니다.

### 근거와 신뢰도를 따라 탐색하는 시스템 그래프

![Spring, MyBatis, SQL, MariaDB 구성 요소와 관계를 레이어별로 보여 주는 시스템 그래프 화면](./docs/images/system-graph.jpg)

Application, API, Persistence, SQL, Database 레이어를 함께 보면서 선언·정적 분석·추론 관계를 필터링할 수 있습니다. 이름이 같은 노드는 `UserController.updateUser`, `UserService.updateUser`, `UserMapper.updateUser`, `UserMapper.updateUser (SQL)`처럼 선언 문맥으로 구분됩니다. 노드를 선택하면 이 구성 요소가 포함된 요청 기능, HTTP 진입점, 도달하는 데이터 대상과 읽기·쓰기 동작을 확인하고 해당 요청 흐름으로 바로 이동할 수 있습니다.

## 현재 확인할 수 있는 것

- Controller의 클래스·메서드 라우트를 합친 HTTP endpoint
- TypeScript·JavaScript의 `fetch` 계열 래퍼와 API client 호출을 실제 backend endpoint에 연결한 브라우저→서버 경로
- Controller → Service → Mapper → SQL → Table 흐름
- Controller → Service → Spring Data repository → JPA entity table 흐름
- `SELECT`, `INSERT`, `UPDATE`별 읽기·쓰기 테이블
- 소스 DDL 또는 DB metadata에서 얻은 PK, FK, 컬럼을 포함한 테이블 카탈로그
- 선언된 FK와 SQL `JOIN`에서 추론한 관계의 구분
- endpoint 관점의 하류 영향과 table 관점의 상류 영향
- 파일·행 위치를 포함한 근거, 신뢰도, 분석 coverage와 진단
- 서버가 제공하는 분석기 목록을 이용한 프로젝트별 분석기 선택
- 등록 프로젝트와 연결된 스냅샷·실행 이력을 확인 후 삭제하는 프로젝트 관리
- 보존된 스냅샷 사이의 구조 변경, 필드별 전후 값, 영향 범위와 코드 근거 비교
- 그래프 규칙이 찾은 구조적 위험과 프로젝트별 확인·해결·억제 상태, 검토 메모와 선택적 만료 시각
- 추론 관계의 확인·숨김·보류 판단과 메모·만료 시각, 숨김 판단이 반영된 그래프·ERD 투영
- 재시작 뒤에도 복원되는 로컬 스냅샷, 중단 실행 복구와 분석기별 `reused` 실행 상태
- 브라우저 새로고침 뒤에도 이어지는 분석 진행률, 명시적인 취소와 실패 실행 재시도
- 소스 변경 여부, 구성 요소별 연결 진단, 현재 분석 대기열과 프로젝트별 분석기 설정
- 외부 전송 없이 내려받는 Markdown·JSON·GraphML 분석 결과
- batch ID로 중복 수집을 막는 로컬 runtime evidence API
- 수집된 실행 관계와 정적 관계를 `일치`·`실행에서만 관찰`·`코드에서만 확인`으로 나눈 검토 목록
- 최신 로컬 스냅샷의 정규화된 HTTP·메시지 계약으로 만든 프로젝트 사이 연결 후보
- 컬럼 근거가 있는 경로와 테이블 수준 후보를 구분한 필드→요청·흐름 계보 및 민감 필드 표시
- 선택한 구성 요소의 evidence path에 적용되는 `CODEOWNERS` 후보와 이름·경로가 가까운 테스트 추천
- 프로젝트·선택 구성 요소·메모·화면 주소를 현재 브라우저에 보관하는 저장된 조사
- 안정적인 plugin ID와 문자열 기반 graph kind를 사용하는 확장 계약
- 프로젝트 상대 경로 기반의 lazy 파일 트리와 다중 소스 탭
- 현재 파일·선택 코드·graph evidence에 근거한 로컬 AI 대화
- 그래프 사실로 만든 기능 요약·단계별 관계 설명과 선택적 로컬 AI 자연어 검색
- 분석된 테이블·컬럼·관계를 컨텍스트로 사용하는 자연어 SQL 생성과 참조 검증

정적 분석으로 확정할 수 없는 관계는 사실처럼 만들지 않습니다. Reflection, 동적 SQL, AOP, 저장 프로시저처럼 소스만으로 해석하기 어려운 부분은 가능한 관계 또는 진단으로 남깁니다.

## 가장 빠른 실행

필요한 도구는 Docker Desktop 또는 Docker Engine과 Compose v2, `make`, `curl`입니다.

```bash
make init
make up
make smoke
```

`make init`은 `.env.example`을 바탕으로 `.env`를 만들고 데모 MariaDB 비밀번호를 로컬에서 무작위로 생성합니다. 기존 `.env`는 덮어쓰지 않습니다.

브라우저에서 [http://127.0.0.1:3000](http://127.0.0.1:3000)을 열면 저장소의 `samples/order-service`와 데모 MariaDB를 연결한 프로젝트가 자동 등록·분석됩니다. 별도의 연결 정보 입력 없이 먼저 전체 기능을 둘러볼 수 있습니다.

전체 컨테이너는 loopback 주소에만 공개됩니다.

| 서비스 | 기본 주소 | 용도 |
|---|---|---|
| Web | `http://127.0.0.1:3000` | React 탐색 화면 |
| API | `http://127.0.0.1:8080` | Spring Boot 분석 API |
| Demo MariaDB | `127.0.0.1:3307` | 실제 metadata 분석용 샘플 DB |

종료할 때는 `make down`을 실행합니다. 이 명령은 컨테이너를 내리지만 MariaDB와 분석 상태 볼륨은 보존합니다.

## IDE 코드 워크스페이스

`코드 워크스페이스`에서는 현재 프로젝트의 소스 루트를 한 번에 직렬화하지 않고 폴더를 펼칠 때마다 한 단계씩 읽습니다. 파일을 선택하면 읽기 전용 editor 탭으로 열리며 line number, 언어, 파일 크기와 잘림 여부를 확인할 수 있습니다. AI 근거에서 파일을 선택해도 같은 editor 탭으로 이동합니다.

파일 API는 프로젝트에 등록된 canonical root 안의 상대 경로만 받습니다. `..` 또는 절대 경로, symlink, VCS·dependency·build 디렉터리와 일반적인 credential 파일은 트리와 내용 조회에서 제외됩니다. UTF-8 text가 아닌 파일은 코드로 표시하지 않습니다.

큰 파일은 현재 화면 주변 줄만 DOM에 렌더링합니다. 비정상적으로 긴 한 줄은 브라우저 layout 보호를 위해 4,096자까지만 표시하고 화면에 잘림을 알리며, 서버에서 읽은 원문과 분석 입력은 변경하지 않습니다.

Docker에서 다른 프로젝트를 열 때는 브라우저 파일 업로드를 사용하지 않습니다. `.env`의 `ANALYSIS_SOURCE_ROOT`를 호스트 프로젝트 절대 경로로 지정해 read-only mount한 뒤, 새 프로젝트 화면의 폴더 탐색기에서 프로젝트를 선택합니다. `ANALYSIS_CONTAINER_ROOT`로 탐색기에 표시할 루트 이름을 정할 수 있으며 사용자가 컨테이너 절대 경로를 직접 입력할 필요는 없습니다.

## 첫 분석 따라가기

`samples/order-service`에는 Controller, Service, MyBatis interface·XML, annotation SQL과 FK가 포함되어 있습니다. 분석이 끝나면 다음 경로를 먼저 확인해 볼 수 있습니다.

1. `GET /api/orders/{orderId}` endpoint를 선택합니다.
2. `OrderController.getOrder`에서 `OrderService.getOrder`로 이어지는 호출을 확인합니다.
3. `OrderMapper.findOrderDetail`의 SQL과 `orders`, `customers`, `order_items` 읽기 관계를 확인합니다.
4. SQL `JOIN` 근거와 `schema.sql`의 FK 근거가 별도로 표시되는지 확인합니다.
5. `orders` 테이블을 중심으로 전환해 이 테이블을 읽거나 쓰는 endpoint와 Mapper를 역방향으로 탐색합니다.

쓰기 흐름은 `POST /api/orders`에서 확인할 수 있습니다. `customers`를 읽고 `inventory`를 갱신한 뒤 `orders`와 `order_items`에 쓰는 경로가 서로 다른 연산으로 표시됩니다.

시스템 그래프에서 메서드의 qualified name이나 endpoint 경로를 검색하면 직접 일치한 노드만 고립시키지 않고 분석에 설정된 깊이까지 상류·하류 경로를 함께 표시합니다. 검색 결과와 그래프 라벨은 단순 메서드명 대신 선언 주체, 간결한 시그니처, 모듈과 노드 역할을 이용해 충돌을 해소합니다. 선택 상세에는 해당 노드가 재사용되는 모든 요청 기능 수와 대표 기능, 각 HTTP 진입점, 데이터·외부 대상, 전체 유입·유출 관계 수가 표시됩니다.

동일한 `updateUser` label이 여러 계층에 있어도 원본 graph ID를 바꾸지 않고 표시 문맥만 다음처럼 확장합니다.

| 분석된 정의 | 그래프·검색 표시 | 선택 상세에서 확인하는 문맥 |
|---|---|---|
| Controller method | `UserController.updateUser` | HTTP 진입점과 전달 대상 |
| Service method | `UserService.updateUser` | 포함된 요청 기능과 downstream 호출 |
| Mapper method | `UserMapper.updateUser` | 이 Mapper를 공유하는 여러 요청 기능 |
| MyBatis statement | `UserMapper.updateUser (SQL)` | SQL command와 읽기·쓰기 데이터 대상 |

같은 owner 안의 overload는 package를 줄인 signature로, owner와 signature까지 같으면 module 이름으로 한 단계 더 구분합니다. 기능 카드는 현재 snapshot에 실제로 존재하는 flow ID만 가리키며, 선택하면 해당 근거 기반 요청 흐름으로 이동합니다.

기본 `자동` 방향은 endpoint에서 테이블 쪽으로, table에서 호출자 쪽으로 확장하고 일반 로직은 양방향 문맥을 제공합니다. 일반 로직을 선택했을 때는 상류 가지가 계속 상류로, 하류 가지가 계속 하류로 진행되므로 중간 노드의 형제 호출로 옆길이 폭발하지 않습니다. `실행 흐름`, `구조`, `전체` 관계 범위를 별도로 선택할 수 있으며, 검색 결과가 큰 경우에는 화면 복잡도를 제한한 사실을 안내합니다.

큰 저장소에서도 브라우저가 전체 graph JSON을 받은 뒤 앞부분만 자르지 않습니다. 초기 스냅샷은 레이어와 연결성을 반영한 대표 경로를 포함하고, 시스템 그래프 검색·필터·영향도 탐색은 백엔드가 원본 스냅샷에서 매번 bounded subgraph를 계산합니다. 정확한 메서드명과 signature 일치를 우선하며 응답에는 전체/표시 노드·관계 수와 잘림 사유가 함께 포함됩니다.

관계 지도는 중심성이 높은 대표 테이블을 개요로 보여 주고, 테이블명뿐 아니라 컬럼명과 데이터 타입으로도 검색할 수 있습니다. 검색하거나 테이블을 선택하면 전체 연결 컴포넌트를 다시 펼치지 않고 직접 일치한 테이블과 1-hop FK·SQL JOIN 이웃으로 집중합니다. 자기참조 FK는 전용 loop로 표시하며, 전체 컬럼과 읽기·쓰기 경로는 테이블 목록의 상세 패널에서 확인합니다.

## 변경과 분석 판단 검토하기

`분석 운영 → 변경 리뷰`에서는 보존된 두 스냅샷을 고르고 노드, 관계, 테이블, 요청 흐름의 추가·삭제·수정을 비교합니다. 변경 필드, 이전·이후 값과 양쪽 코드 근거, 제한된 영향 주변부를 함께 보여 주며 다른 프로젝트의 스냅샷은 비교 대상으로 사용할 수 없습니다. 보존된 스냅샷이 하나뿐이면 비교 불가 이유를 그대로 안내합니다.

`영향도 · 발견사항 → 발견사항`에서는 규칙이 찾아낸 신호를 `검토 필요`, `확인됨`, `해결됨`, `억제됨`으로 관리하고 메모와 재검토 시각을 남길 수 있습니다. 만료 시각이 지나면 유효 상태는 다시 `검토 필요`가 되지만 과거 판단 문맥은 로컬에 남습니다. 같은 stable finding ID가 다음 분석에서도 나오면 저장한 판단을 새 스냅샷에 다시 결합합니다.

같은 화면의 `관계 검토`는 SQL join처럼 분석기가 추론한 graph·table 관계만 모아 `확인됨`, `숨김`, `보류`, `미검토`로 분류합니다. 숨긴 관계는 그래프와 ERD, 관계가 포함된 상세·비교 투영에서 제외되지만 원본 분석 스냅샷이나 flow fact를 수정하지 않습니다. 확인됨과 보류도 실행 관찰을 뜻하지 않으며 사용자의 검토 metadata로만 유지됩니다.

## 로컬 운영 상태와 연결 관리

`분석 운영 → 환경 · 연결`은 로컬 API, 선택 프로젝트의 DB, 로컬 AI, 분석 실행 상태를 각각 표시합니다. 소스 최신성은 현재 읽을 수 있는 파일의 content manifest를 마지막 분석 기준과 비교한 결과이며, 확인만으로 새 분석을 실행하거나 선택한 스냅샷을 바꾸지 않습니다. 전체 분석 큐에서는 실행·대기 위치를 확인하고, 진행 중인 작업은 협력적으로 취소해 직전 완료 스냅샷을 유지할 수 있으며, 실패·부분 완료·미지원·취소 실행은 새 run ID로 다시 시도할 수 있습니다.

프로젝트 이름과 분석기 선택도 이 화면에서 바꿉니다. 새 DB 연결은 허용된 JDBC driver·URL만 받아 제한 시간 안에 읽기 전용 연결을 두 번 확인한 뒤 교체하며, 실패하면 기존 등록을 유지합니다. 접속 비밀번호와 원문 JDBC URL은 설정·상태 응답에 다시 포함하지 않고 로컬 분석 상태 파일에도 저장하지 않습니다.

## 자연어로 요청 기능 찾기

`요청 흐름` 화면은 endpoint URL을 기능명으로 그대로 반복하지 않습니다. 분석된 각 흐름에서 프런트엔드 호출 함수, Controller handler, 연결 메서드, Service, Mapper·Repository, SQL operation, Table을 모아 구조적 기능 프로필을 만들고, 모델 연결 여부와 관계없이 다음 정보를 표시합니다.

- 사용자가 인식하는 기능 제목과 한 문장 처리 요약, 그 기능에 속한 여러 요청 흐름
- 프런트엔드 호출 함수, HTTP 진입점과 처리 handler, 소속 module
- 같은 이름이라도 선언 주체와 기능 문맥으로 구분한 연관 메서드 목록
- 연결된 Service, 데이터 접근 구성 요소, Table, 읽기·쓰기 operation
- 각 단계의 graph 깊이, 유입 관계(`CALLS_API`, `ROUTES_TO`, `CALLS`, `EXECUTES`, `READS`, `WRITES`)와 역할 설명

자연어 검색은 Enter 또는 `기능 찾기`를 눌렀을 때만 실행됩니다. 로컬 AI가 연결되어 있으면 먼저 분석 graph에서 동적으로 추출한 제한된 어휘로 검색 의도를 확장하고, 구조적으로 관련 있는 bounded 후보를 사용자가 이해하는 기능 단위로 묶어 다시 정렬합니다. 모델이 반환한 feature·flow reference는 실제 snapshot에 존재하는지 서버가 검증하며, 하나의 흐름을 여러 기능에 중복 배정하거나 결과 한도를 넘어 일부만 남는 기능 그룹은 채택하지 않습니다. `F1` 같은 내부 후보 키는 검증된 흐름 제목으로 치환되어 화면에 노출되지 않고, 모델은 graph node나 edge를 추가할 수 없습니다. 모델이 없거나 응답·JSON·언어 검증에 실패하면 공통 API 업무 경로와 route, symbol, operation, table 용어를 이용한 구조 그룹과 설명으로 즉시 돌아갑니다.

전체 검색(`⌘ K`)에서도 이름이 직접 일치하는 구성 요소와 별도로 자연어 기능 검색을 선택할 수 있습니다. 검색 결과와 선택 흐름에는 `모델 보조` 또는 `그래프 설명` 출처가 표시되어 의미 해석과 분석 사실의 경계를 구분합니다.

### 공개 샘플로 확인하기

저장소의 `samples/order-service`에는 프런트엔드 요청 함수와 Spring·MyBatis·SQL 구현이 함께 들어 있습니다. 기본 분석이 끝난 뒤 `주문 생성`이나 `주문 조회`처럼 사용자 기능을 검색하면 브라우저 요청에서 endpoint, Controller, Service, Mapper, SQL과 Table로 이어지는 공개 샘플 경로를 확인할 수 있습니다. 별도의 실제 프로젝트 이름, 소스 구조나 분석 결과는 문서와 예제에 포함하지 않습니다.

## 데모 MariaDB 연결

Compose의 `demo-db`는 처음 시작할 때 [`schema.sql`](./samples/order-service/src/main/resources/schema.sql)을 실행하며, 기본 프로젝트에는 자동으로 연결됩니다. 별도 프로젝트를 만들거나 연결을 다시 시험할 때는 환경에 따라 다음 주소를 사용합니다.

- Docker로 실행 중인 API: host `demo-db`, port `3306`
- 호스트에서 직접 실행 중인 API: host `127.0.0.1`, port는 `.env`의 `DEMO_DB_PORT`
- database와 username: `.env`의 `DEMO_DB_NAME`, `DEMO_DB_USER`
- password: `make init`이 생성한 `.env`의 `DEMO_DB_PASSWORD`

비밀번호는 API 응답, 로그, 분석 evidence에 포함되지 않습니다. 분석기는 metadata만 읽으며 애플리케이션의 DDL, DML, 임의 SQL을 실행하지 않습니다.

## 로컬 AI 연결

AI 패널은 기본적으로 비활성 상태이며 가짜 답변을 만들지 않습니다. Ollama, LM Studio, vLLM처럼 OpenAI-compatible chat completion API를 제공하는 로컬 모델을 연결할 수 있습니다. Docker에서 호스트 모델을 사용할 때는 `.env`에 다음 값을 추가합니다.

```dotenv
SYSTEM_GRAPH_ASSISTANT_ENDPOINT=http://host.docker.internal:11434/v1
SYSTEM_GRAPH_ASSISTANT_MODEL=<local-model-name>
SYSTEM_GRAPH_ASSISTANT_API_KEY=
SYSTEM_GRAPH_ASSISTANT_PROVIDER=OpenAI-compatible local
SYSTEM_GRAPH_ASSISTANT_CONNECT_TIMEOUT=2s
SYSTEM_GRAPH_ASSISTANT_REQUEST_TIMEOUT=120s
SYSTEM_GRAPH_ASSISTANT_STATUS_TIMEOUT=30s
SYSTEM_GRAPH_ASSISTANT_MAX_REQUEST_BYTES=131072
SYSTEM_GRAPH_ASSISTANT_MAX_CONCURRENT_REQUESTS=2
SYSTEM_GRAPH_FLOW_SEMANTICS_MODEL_ENABLED=true
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_QUERY_CHARS=500
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_VOCABULARY_TERMS=800
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_CANDIDATE_FLOWS=24
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_RESULTS=12
SYSTEM_GRAPH_FLOW_SEMANTICS_MAX_PROMPT_CHARS=24000
SYSTEM_GRAPH_FLOW_SEMANTICS_CACHE_ENTRIES=256
SYSTEM_GRAPH_QUERY_GENERATION_ENABLED=true
SYSTEM_GRAPH_QUERY_GENERATION_MAX_REQUEST_CHARS=2000
SYSTEM_GRAPH_QUERY_GENERATION_MAX_SELECTED_TABLES=12
SYSTEM_GRAPH_QUERY_GENERATION_MAX_CONTEXT_TABLES=24
SYSTEM_GRAPH_QUERY_GENERATION_MAX_COLUMNS_PER_TABLE=80
SYSTEM_GRAPH_QUERY_GENERATION_MAX_PROMPT_CHARS=24000
SYSTEM_GRAPH_QUERY_GENERATION_MAX_SQL_CHARS=20000
SYSTEM_GRAPH_QUERY_GENERATION_MAX_PARAMETERS=32
VITE_ASSISTANT_STATUS_TIMEOUT_MS=35000
```

백엔드를 호스트에서 직접 실행한다면 endpoint host를 `127.0.0.1`로 바꿉니다. 허용되는 host는 `localhost`, `127.0.0.1`, `::1`, `host.docker.internal`뿐이며 브라우저에서 임의 URL을 입력할 수 없습니다.

vLLM은 실행할 때 지정한 모델명과 클라이언트가 보내는 모델명이 일치해야 합니다. 특정 모델명을 문서나 코드에 고정하지 않고, 실행 중인 서버가 광고하는 ID를 확인해 `.env`의 `SYSTEM_GRAPH_ASSISTANT_MODEL`에 사용합니다. API key를 설정한 서버라면 아래 요청에도 같은 Bearer token을 추가합니다.

```bash
curl --fail --silent http://127.0.0.1:<vllm-port>/v1/models | jq -r '.data[].id'
```

Docker로 실행하는 백엔드는 loopback에 bind된 vLLM에 직접 접근할 수 없으므로 endpoint를 `http://host.docker.internal:<vllm-port>/v1`로 설정합니다. 상태 확인은 `/v1/models`, 실제 질문은 `/v1/chat/completions`를 사용합니다. Docker Desktop의 host gateway 지연을 포함해 확인할 수 있도록 backend 상태 timeout은 기본 30초이고, Web은 이 probe를 기다리도록 35초를 사용합니다. 연결 자체가 실패하면 별도의 2초 connect timeout이 먼저 적용됩니다. 큰 모델의 최초 lazy load가 120초를 넘는 환경에서는 `SYSTEM_GRAPH_ASSISTANT_REQUEST_TIMEOUT`만 로컬 `.env`에서 늘립니다.

`VITE_ASSISTANT_STATUS_TIMEOUT_MS`는 프런트엔드 빌드 시 주입되므로 값을 바꾼 뒤에는 프런트엔드 이미지를 다시 빌드합니다.

질문마다 전체 저장소를 보내지 않고 현재 파일, 사용자가 선택한 코드, 질문과 관련된 graph evidence를 크기 제한 안에서 고릅니다. 설정 파일의 password·secret·token 계열 값은 모델 context에서 가리고, 대화 내용은 브라우저 저장소에 보관하지 않습니다. 모델 답변과 서버가 확인한 소스 근거는 UI에서 분리해 표시합니다.

요청 흐름의 자연어 검색도 같은 local-only transport와 동시 요청 제한을 공유합니다. 이때 모델에는 소스 전문 대신 서버가 만든 bounded vocabulary와 graph 후보 facts만 전달하고, 결과는 snapshot의 실제 flow ID에 다시 결합합니다. 기능 설명은 표현 계층일 뿐 분석 결과를 덮어쓰거나 snapshot에 저장하지 않습니다.

SQL 쿼리 스튜디오도 같은 로컬 모델 연결을 사용합니다. 모델에는 최신 snapshot에서 고른 테이블 이름, 컬럼 타입, PK·관계 키와 테이블 관계만 전달하며 행 데이터나 접속 비밀번호는 포함하지 않습니다. 사용자가 테이블을 선택하지 않으면 요청의 식별자와 관계 중심성을 기준으로 bounded context를 구성하고, 선택하면 해당 테이블과 직접 관계가 있는 이웃을 우선합니다.

백엔드는 JVM의 기본 proxy를 사용하지 않고 허용된 로컬 endpoint에 직접 연결합니다. 요청 body와 응답, context, 대화 이력, 동시 모델 호출 수에 각각 상한을 두며 모델이 반환한 `[source N]`이 실제 제공한 근거 범위 안에 있을 때만 grounded 답변으로 표시합니다.

## 자연어로 SQL 만들기

`SQL 쿼리 스튜디오`에서는 원하는 데이터, 조건, 집계와 정렬 기준을 자연어로 입력해 분석된 스키마에 맞는 SQL을 만들 수 있습니다. 데이터 카탈로그에서 테이블을 연 뒤 `이 테이블로 쿼리 만들기`를 선택하거나, 스튜디오에서 여러 테이블을 직접 고를 수 있습니다. 아무 테이블도 고르지 않으면 요청과 관련성이 높은 테이블과 관계 이웃을 서버가 동적으로 선택합니다.

기본 `조회 전용` 모드는 `SELECT`만 허용합니다. `변경 허용`을 명시적으로 선택하면 `INSERT`, `UPDATE`, `DELETE`도 생성할 수 있지만 DDL, 프로시저 호출, 다중 문장과 `WHERE` 없는 `UPDATE`·`DELETE`는 서버 검증을 통과하지 못합니다. 모델이 반환한 테이블 ref와 컬럼 ref는 최신 snapshot의 실제 항목으로 다시 해석하고, SQL 본문의 schema-qualified 테이블과 alias-qualified 컬럼도 별도로 확인합니다.

생성 결과에는 SQL과 함께 다음 정보가 표시됩니다.

- 문장 유형과 모델이 선택한 SQL dialect
- 입력해야 할 파라미터 이름·타입·설명
- snapshot에서 확인된 테이블, 별칭과 사용 컬럼
- 모델이 전제한 가정과 민감 컬럼·변경 쿼리 주의사항

이 기능은 SQL을 생성하고 검토할 수 있게 할 뿐 데이터베이스에 연결하거나 실행하지 않습니다. 실제 환경에 적용하기 전에는 실행 계획, 인덱스, 트랜잭션, 권한과 결과 노출 범위를 별도로 확인해야 합니다.

## 내 프로젝트 분석하기

Docker에서는 호스트 파일을 명시적으로 읽기 전용 mount해야 합니다. `.env`의 `ANALYSIS_SOURCE_ROOT`를 분석할 프로젝트의 절대 경로로 바꾸고 스택을 다시 시작합니다.

```dotenv
ANALYSIS_SOURCE_ROOT=/Users/me/develop
ANALYSIS_CONTAINER_ROOT=/workspace/develop
ANALYSIS_BOOTSTRAP_SOURCE=/workspace/develop/my-project
```

```bash
make down
make up
```

그다음 새 프로젝트 화면의 폴더 탐색기에서 `develop` 아래 프로젝트를 선택합니다. 탐색기는 백엔드가 허용한 루트만 보여주며 root 식별자와 상대 경로만 API로 주고받습니다. `ANALYSIS_BOOTSTRAP_SOURCE`는 시작할 때 자동 등록할 프로젝트가 있을 때만 지정합니다. 백엔드는 선택 결과를 canonical path로 다시 확인하고 이 경로만 분석하며 mount는 read-only입니다. 여러 저장소를 동시에 허용하려면 로컬 개발 방식으로 실행하고 `SYSTEM_GRAPH_ANALYSIS_ALLOWED_ROOTS`에 쉼표로 구분한 canonical path를 전달할 수 있습니다.

데모가 아닌 프로젝트를 소스만으로 분석할 때는 Compose 실행 환경에 `ANALYSIS_BOOTSTRAP_DATABASE_URL=`을 명시하면 데모 MariaDB가 분석 결과에 결합되지 않습니다. 별도 읽기 전용 DB를 연결하려면 `ANALYSIS_BOOTSTRAP_DATABASE_URL`, `ANALYSIS_BOOTSTRAP_DATABASE_USERNAME`, `ANALYSIS_BOOTSTRAP_DATABASE_PASSWORD`, `ANALYSIS_BOOTSTRAP_DATABASE_SCHEMA`를 함께 지정합니다.

분석은 프로젝트 등록 요청과 분리된 백그라운드 작업으로 실행됩니다. 스냅샷이 준비되기 전 화면은 분석 상태를 짧게 조회하며 완료되면 자동으로 최신 결과를 표시합니다. 빌드 결과, VCS metadata, dependency 디렉터리와 일반적인 비밀 파일은 탐색 단계에서 하위 폴더 진입 전 제외하므로 일시적인 Git metadata 파일 변화가 전체 분석을 중단시키지 않습니다. 표준 JVM·JavaScript·Python·Go·Rust·PHP 모듈 표식을 가진 원본과 소스 topology가 겹치는 하위 배포 스냅샷도 프로젝트별 폴더 이름을 가정하지 않고 제외합니다.

분석 스냅샷, 실행 이력, 소스 manifest와 분석기별 contribution은 `analysis-state` 로컬 Docker volume에 원자적으로 저장됩니다. DB URL·사용자명·비밀번호는 이 상태 파일에 저장하지 않습니다. 다시 분석할 때는 대상 저장소의 Git ignore 규칙으로 고른 파일에 SHA-256 지문을 만들고, 각 분석기가 선언한 입력 파일 집합의 지문이 같으면 이전 contribution을 재사용합니다. Java 변경은 Spring·MyBatis처럼 그 파일을 입력으로 쓰는 분석기만 무효화하며 SQL DDL 분석 결과는 그대로 재사용할 수 있습니다. 프로세스가 분석 중 종료되면 다음 시작 시 남아 있던 `queued`·`running` 실행을 완료된 실패 상태로 복구하므로 진행률과 실행 이력이 영구히 멈춰 보이지 않습니다.

JVM에는 프로젝트마다 최신 graph snapshot 하나만 상주시킵니다. 실행 이력 화면에 필요한 coverage, 분석기 실행 상태, 진단과 단계별 시간은 run summary에 별도로 보존하므로 과거 graph 전체를 다시 펼치지 않습니다. 보존 중인 과거 snapshot이 ID로 명시적으로 요청될 때만 gzip 파일에서 지연 로딩하고 메모리에 붙잡아 두지 않으며, 분석기 contribution cache도 실제 분석 한 건 동안만 읽습니다. 따라서 snapshot 보존 개수는 복구 범위를 정하지만 정상 상태의 상주 graph 개수를 늘리지 않습니다.

보존 개수와 안전 한도는 `.env`에서 조정할 수 있습니다.

```dotenv
SYSTEM_GRAPH_STATE_ENABLED=true
SYSTEM_GRAPH_INCREMENTAL_ENABLED=true
SYSTEM_GRAPH_SNAPSHOT_RETENTION=5
SYSTEM_GRAPH_MAX_STATE_FILE_BYTES=268435456
SYSTEM_GRAPH_MAX_CONCURRENT_ANALYSES=1
```

대형 저장소 분석이 겹쳐 JVM 메모리를 밀어내지 않도록 분석 작업은 기본 한 건씩 실행됩니다. 값은 환경에 맞게 늘릴 수 있지만, 각 Java 파일의 AST를 compact declaration으로 바꾼 뒤 즉시 해제하는 방식과 함께 사용하는 것을 전제로 합니다.

## 런타임 관찰 근거 연결

애플리케이션 계측기는 노드 ID 또는 유일한 qualified name을 이용해 관찰한 관계를 로컬 API로 보낼 수 있습니다. 같은 `batchId`를 재전송해도 다시 합산하지 않습니다. qualified name이 여러 모듈에 존재하면 임의로 고르지 않고 정확한 node ID를 요구합니다.

```bash
curl --fail --silent \
  --request POST \
  --header 'Content-Type: application/json' \
  --data '{
    "batchId":"collector-run-42",
    "producer":"local-otel-bridge",
    "relations":[{
      "sourceNodeId":"method:module::main:example.Controller#load()",
      "targetNodeId":"method:module::main:example.Service#load()",
      "kind":"CALLS",
      "observedCount":12
    }]
  }' \
  http://127.0.0.1:8080/api/projects/<project-id>/runtime-evidence
```

런타임 근거는 로컬 상태 저장소에 남고 다음 정적 재분석에도 다시 병합됩니다. 기존 정적 간선이 있으면 `runtimeObserved` 메타데이터와 관찰 횟수를 보강하며, 없으면 `OBSERVED` 관계로 추가합니다. 이 API는 수집 경계만 제공하므로 대상 애플리케이션에 특정 agent나 SDK를 강제로 설치하지 않습니다.

## 검토 허브에서 조사 이어가기

사이드바의 `검토 허브`(`/review`)는 최신 분석 스냅샷을 바꾸지 않는 읽기 전용 투영을 한곳에 모읍니다. 런타임 관찰이 병합된 관계는 코드와 실행이 일치하는지, 실행에서만 보였는지, 정적 분석에만 있는지를 나누어 표시합니다. 실행 근거를 아직 수집하지 않았다면 `코드에서만 확인`은 미사용이나 장애를 뜻하지 않으며, 단지 현재 로컬 관찰 범위에서 확인되지 않았다는 의미입니다.

여러 프로젝트가 등록되어 있으면 최신 스냅샷의 정규화된 HTTP method·path와 메시지 계약을 비교해 프로젝트 사이 연결 후보를 만듭니다. HTTP 호출이 method·path가 같은 다른 프로젝트 endpoint 하나에만 대응할 때 `계약 일치`, 대상이 여러 개이거나 역할이 불명확할 때 `연결 후보`로 구분합니다. 등록했지만 아직 분석하지 않은 프로젝트도 목록에는 남되 연결 계산에는 사용하지 않습니다. 이는 코드 계약의 일치 여부이지 실제 배포 환경의 서비스 주소, 라우팅, 버전이나 호출 성공을 확인한 결과는 아닙니다.

필드 계보는 SQL·매핑 evidence에서 컬럼을 직접 확인한 `컬럼 근거 있음`과 테이블 연결에서 확장한 `테이블 기준 추정`을 분리합니다. 민감 필드는 설정 가능한 이름·metadata 분류 규칙으로 표시합니다. 검토할 graph 구성 요소를 고르면 일반적인 `CODEOWNERS` 위치와 glob 규칙에서 마지막으로 일치한 담당 후보, 그리고 가까운 로컬 테스트 파일을 추천하지만 담당 배정이나 테스트 통과를 대신하지는 않습니다.

조사 이름, 현재 프로젝트, 선택한 구성 요소 ID, 메모와 화면 주소는 서버가 아니라 현재 브라우저의 로컬 저장소에만 보관됩니다. 다른 프로젝트의 조사를 열면 프로젝트 전환 뒤 선택 범위를 이어서 복원하며, 삭제 직후에는 같은 화면에서 되돌릴 수 있습니다. 다른 브라우저나 기기로 동기화되지 않고 브라우저 데이터를 지우면 함께 사라집니다. Markdown·JSON·GraphML 내려받기는 저장된 조사 메모나 가변적인 검토 overlay가 아니라 서버의 최신 불변 분석 스냅샷을 대상으로 합니다.

검토 허브의 네 가지 분석 API는 서로 독립적으로 로드합니다. 런타임 비교, 프로젝트 연결, 필드 계보 중 한 요청이 실패해도 성공한 섹션은 유지하고 실패한 부분에만 다시 확인할 수 있는 오류를 표시합니다.

잘못 등록한 프로젝트는 프로젝트 카드의 휴지통 버튼에서 삭제할 수 있습니다. 이 작업은 Atlascope의 등록 정보, 분석 스냅샷과 실행 이력만 지우며 읽기 전용으로 연결한 소스 파일과 데이터베이스 원본은 변경하지 않습니다.

## 로컬 개발

호스트 개발에는 Java 21, Maven 3.9, Node.js 22와 Corepack이 필요합니다. 프런트엔드는 `pnpm-lock.yaml`과 `packageManager` 버전을 사용합니다. 별도 도구 설치 없이 확인하려면 Docker 실행이 가장 간단합니다.

터미널 하나에서 API를 실행합니다.

```bash
make backend
```

다른 터미널에서 Vite 개발 서버를 실행합니다.

```bash
make frontend
```

개발 UI는 [http://127.0.0.1:5173](http://127.0.0.1:5173)에서 열리고 `/api` 요청을 `127.0.0.1:8080`으로 proxy합니다. `make backend`는 현재 저장소 루트를 기본 허용 경로로 설정합니다.

전체 검증은 다음 명령으로 실행합니다.

```bash
make verify
```

이 명령은 백엔드 테스트, 존재하는 프런트엔드 lint·test script, production build와 Docker Compose 구성 검증을 순서대로 수행합니다. 실행 중인 Compose 스택의 health endpoint는 `make smoke`로 별도 확인합니다.

기본 포트가 이미 사용 중이면 `.env`를 고치지 않고 한 번만 포트를 덮어쓸 수도 있습니다.

```bash
BACKEND_PORT=18081 FRONTEND_PORT=13000 make up
BACKEND_PORT=18081 FRONTEND_PORT=13000 make smoke
```

## 구조

```text
frontend/                 React + TypeScript explorer
backend/                  Spring Boot API와 정적 분석 pipeline
samples/order-service/    결정적인 분석·시연 fixture
docs/                     제품 범위와 아키텍처 결정
scripts/                  로컬 실행·검증 helper
docker-compose.yml        loopback 전용 통합 실행 환경
```

분석 pipeline은 소스 탐색, TypeScript·JavaScript 브라우저 요청 분석, Spring Java AST 분석, Spring Data JPA 분석, MyBatis 분석, SQL DDL 분석, 선택적 MariaDB metadata 수집, 프런트엔드 요청과 endpoint 결합, 정규화된 fact 결합, evidence graph 생성 순서로 동작합니다. 자세한 원칙과 확장 계약은 [`docs/architecture.md`](./docs/architecture.md), 품질 기준은 [`docs/product-scope.md`](./docs/product-scope.md)에서 확인할 수 있습니다.

## 로컬 보안 원칙

- Web, API, MariaDB 포트는 모두 `127.0.0.1`에만 bind합니다.
- 소스는 사용자가 지정한 허용 루트 안에서만 읽고 Docker mount는 read-only입니다.
- symlink로 허용 루트 밖을 벗어나는 경로는 분석 대상으로 취급하지 않습니다.
- 비밀번호는 저장소에 넣지 않고 `.env`에 로컬 생성하며 `.env`는 Git에서 제외합니다.
- 소스, DB metadata, graph는 외부 모델·telemetry·호스팅 서비스로 전송하지 않습니다.
- runtime evidence 수집은 loopback API에서만 받고 batch ID와 집계 관계만 저장합니다.
- evidence에는 프로젝트 상대 경로와 정리된 snippet만 사용합니다.
- AI endpoint는 서버 설정의 로컬 host allowlist로 제한하고 prompt·응답 전문을 로그에 남기지 않습니다.
- 쿼리 생성 API는 분석 schema만 모델 context에 넣고, 생성된 SQL을 데이터베이스에서 자동 실행하지 않습니다.
- 분석 결과 export는 로컬 API가 바로 내려주며 브라우저와 서버의 중간 캐시에 저장하지 않습니다.

## 문제 해결

`make up`에서 포트 충돌이 나면 `.env`의 `FRONTEND_PORT`, `BACKEND_PORT`, `DEMO_DB_PORT`를 사용하지 않는 포트로 바꿉니다.

MariaDB schema를 처음부터 다시 만들 필요가 있다면 데이터 보존 정책을 확인한 뒤 Compose volume을 명시적으로 제거하고 다시 시작해야 합니다. `make down`은 데이터 손실을 막기 위해 volume을 자동 삭제하지 않습니다.

분석 결과가 일부만 나오는 경우 UI의 diagnostics와 coverage를 먼저 확인합니다. MyBatis `${...}`, provider method, runtime-generated SQL, process 밖 호출은 정적 분석만으로 완전하게 복원되지 않을 수 있습니다. 이때 누락을 숨기지 않고 unresolved 또는 possible 관계로 표시하는 것이 제품의 기본 동작입니다.

## 현재 릴리스의 경계

프로젝트, 최근 분석 snapshot, 실행 이력, 증분 분석 cache, 발견사항·추론 관계 검토와 runtime evidence는 로컬 상태 volume에 유지됩니다. 저장된 조사는 브라우저별 local storage에만 남습니다. 보존된 snapshot 사이는 구조적으로 비교할 수 있지만 analyzer 내부의 파일 단위 dependency invalidation은 아직 제공하지 않습니다. 코드 editor는 안전한 읽기 전용 viewer이며 파일 저장·rename·삭제 기능도 없습니다. TypeScript·JavaScript는 함수 스코프와 호출 위치에서 정적으로 해석 가능한 지역 변수·template·로컬 `/api` HTTP 호출을 endpoint에 연결하지만 일반 함수 호출 graph 전체를 복원하지는 않으며, Kotlin 등 설치된 분석기가 없는 코드는 파일 수와 확장자를 진단으로 남깁니다. 프로젝트 사이 지도는 계약 일치 후보이지 배포 topology가 아니고, 컬럼 근거가 없는 계보는 테이블 수준 후보로 표시합니다. 다음 우선순위는 범용 프런트엔드 symbol graph, Kotlin 분석기, Flyway/Liquibase 보강, export manifest·redaction preview와 OpenTelemetry collector adapter입니다.
