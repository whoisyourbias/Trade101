# DB 및 ERD 컨벤션

스키마의 원본은 [Flyway 마이그레이션](../../backend/src/main/resources/db/migration/)이다. [ERD와 테이블 설명](../db/erd.md)은 병합된 스키마를 설명한다. 스키마 변경 PR에서는 그 PR의 마이그레이션까지 반영한 결과를 문서에 적는다. 적용된 마이그레이션의 변경은 [백엔드 스키마 규칙](backend.md#db-스키마)을 따른다.

## 이름

테이블명과 컬럼명은 영문 소문자 `snake_case`로 작성한다. 아래 규칙은 새 객체에 적용한다. 기존 이름이 규칙과 다르면 테이블 설명에 실제 이름과 예외를 적는다.

| 대상 | 규칙 | 예시 |
| --- | --- | --- |
| 테이블 | 도메인 이름의 복수형 | `customers`, `service_requests` |
| 컬럼 | 용도가 드러나는 이름. 독립 식별자는 `id`, 참조 컬럼은 `<role>_id` | `id`, `created_at`, `customer_id`, `referrer_id` |
| 기본키 | SQL에서 `PRIMARY KEY`와 구성 컬럼을 선언한다. MySQL 인덱스 이름은 `PRIMARY`다. | `PRIMARY KEY (id)`, 공유키의 `PRIMARY KEY (customer_id)` |
| 외래키 | `fk_<table>_<role>`. 같은 테이블을 여러 번 참조하면 역할로 구분한다. | `fk_service_requests_customer`, `fk_service_requests_referrer` |
| 고유 제약 | `uq_<table>_<purpose>`. 단일 컬럼 제약은 컬럼명, 복합 제약은 조합의 용도를 접미어로 쓸 수 있다. | `uq_customers_email`, `uq_service_requests_customer_number` |
| 일반 인덱스 | `ix_<table>_<purpose>`. 조회 용도를 접미어로 쓴다. | `ix_service_requests_status_created_at` |

## Mermaid ERD

- 테이블·컬럼은 실제 SQL 이름을 쓰고 타입과 NULL 여부를 표시한다. NULL 여부는 속성 주석에 `"NULL"` 또는 `"NOT NULL"`로 쓴다. Mermaid에서 그대로 표현하기 어려운 타입은 기본 타입을 쓰고 정확한 SQL 타입과 길이·정밀도는 테이블 설명에 적는다.
- 기본키는 `PK`, SQL에 선언된 외래키는 `FK`, 단일 컬럼 고유 제약은 `UK`로 표시한다. 한 컬럼의 키 역할이 여러 개면 `PK, FK`처럼 병기한다. 복합 키와 제약은 테이블 설명에서 구성 컬럼을 SQL 순서대로 적는다. 복합 UNIQUE에만 참여하는 컬럼에는 개별 `UK`를 붙이지 않는다.
- SQL에 선언된 FK는 관계선으로 그린다. 애플리케이션이 관리하는 논리 관계는 필요할 때 테이블 설명에 그 근거를 적는다.
- 관계선 양 끝에 해당 쪽 행의 최소·최대 개수를 표시한다. 자식의 FK가 필수이면 자식 한 건은 부모 한 건을 참조한다. FK가 비어 있을 수 있으면 부모는 0 또는 1건이다. 부모 쪽 행에 자식이 반드시 존재한다는 별도 제약이 없으면 자식의 최소는 0건이다. 자식 FK의 값 조합이 고유하면 최대 1건이며, 그 외에는 여러 건이다.
- FK를 이루는 컬럼이 자식 PK에 포함되면 식별 관계 `--`, 그 외에는 비식별 관계 `..`를 쓴다. 식별 여부와 선택성은 각각 선과 양 끝 기호로 확인한다.

| 개수 | 왼쪽 끝 | 오른쪽 끝 |
| --- | --- | --- |
| 정확히 하나 | `\|\|` | `\|\|` |
| 0개 또는 1개 | `\|o` | `o\|` |
| 0개 이상 | `}o` | `o{` |
| 1개 이상 | `}\|` | `\|{` |

## 테이블 설명

- 테이블의 역할과 관련 마이그레이션을 적는다. 설명용 예시는 그 용도를 명시한다. 컬럼별 이름, SQL 타입과 길이·정밀도, NULL 허용 여부, 선언된 기본값과 의미를 적는다. 기본값을 선언하지 않은 경우에는 `—`로 표시한다.
- PK와 UNIQUE의 구성 컬럼을 순서대로 적는다. FK는 이름, 참조 컬럼과 대상 컬럼의 순서, 선언한 `ON DELETE`·`ON UPDATE`를 기록한다.
- 모든 인덱스의 이름, 고유 여부, 구성 컬럼을 SQL 순서대로 기록한다. PK와 UNIQUE를 지원하는 인덱스는 해당 키 정의에 함께 적을 수 있다. DB가 자동으로 생성한 FK 지원 인덱스는 자동 생성 여부를 기록한다. 실제 생성 여부는 해당 마이그레이션을 적용한 격리 환경의 `SHOW INDEX`로 확인할 수 있다.

## 설명용 예시

다음은 컨벤션을 설명하기 위한 가상 스키마다.

```mermaid
erDiagram
    customers ||--o| customer_profiles : "프로필을 갖는다"
    customers ||..o{ service_requests : "요청을 등록한다"
    customers |o..o{ service_requests : "요청에서 추천인으로 참조된다"

    customers {
        bigint id PK "NOT NULL"
        varchar(254) email UK "NOT NULL"
    }

    customer_profiles {
        bigint customer_id PK, FK "NOT NULL"
        varchar(80) display_name "NOT NULL"
    }

    service_requests {
        bigint id PK "NOT NULL"
        bigint customer_id FK "NOT NULL"
        bigint referrer_id FK "NULL"
        int request_no "NOT NULL"
        varchar(20) status "NOT NULL"
        datetime(6) created_at "NOT NULL"
    }
```

- **`customers`** 고객 식별 정보. `id`는 고유 인덱스 `PRIMARY (id)`로 식별한다. `email`은 `uq_customers_email (email)` 고유 제약과 같은 이름의 고유 인덱스로 관리한다.
- **`customer_profiles`** 고객당 최대 한 건의 프로필. `customer_id`는 고유 인덱스 `PRIMARY (customer_id)`의 구성 컬럼이자 `customers (id)`를 가리키는 `fk_customer_profiles_customer`의 참조 컬럼이다.

| 테이블 | 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- | --- |
| `customers` | `id` | `BIGINT` | 아니요 | — | 고객 식별자 |
| `customers` | `email` | `VARCHAR(254)` | 아니요 | — | 고객 이메일 |
| `customer_profiles` | `customer_id` | `BIGINT` | 아니요 | — | 프로필 소유 고객 |
| `customer_profiles` | `display_name` | `VARCHAR(80)` | 아니요 | — | 화면 표시 이름 |

- **`service_requests`** 고객의 요청 내역. 고객은 반드시 지정하고 추천인은 생략할 수 있다. `ix_service_requests_status_created_at`은 상태별 생성 시각 조회에 사용한다.

| `service_requests` 컬럼 | SQL 타입 | NULL 허용 | 기본값 | 의미 |
| --- | --- | --- | --- | --- |
| `id` | `BIGINT` | 아니요 | — | 요청 식별자 |
| `customer_id` | `BIGINT` | 아니요 | — | 요청을 등록한 고객 |
| `referrer_id` | `BIGINT` | 예 | — | 추천 고객 |
| `request_no` | `INT` | 아니요 | — | 고객 내부 요청 번호 |
| `status` | `VARCHAR(20)` | 아니요 | `'pending'` | 요청 상태 |
| `created_at` | `DATETIME(6)` | 아니요 | — | 요청 생성 시각 |

| `service_requests` 제약 | 구성 컬럼 | 참조 대상 및 동작 |
| --- | --- | --- |
| `PRIMARY KEY` | `id` | — |
| `fk_service_requests_customer` | `customer_id` | `customers (id)`, `ON DELETE RESTRICT` |
| `fk_service_requests_referrer` | `referrer_id` | `customers (id)`, `ON DELETE SET NULL` |
| `uq_service_requests_customer_number` | `customer_id, request_no` | 고객별 요청 번호의 조합이 고유함 |

| `service_requests` 인덱스 | 고유 여부 | 컬럼 순서 |
| --- | --- | --- |
| `PRIMARY` | 예 | `id` |
| `uq_service_requests_customer_number` | 예 | `customer_id`, `request_no` |
| `ix_service_requests_referrer` | 아니요 | `referrer_id` |
| `ix_service_requests_status_created_at` | 아니요 | `status`, `created_at` |

## PR에서 갱신할 항목

| 스키마 변경 | 같은 PR에서 갱신하는 항목 |
| --- | --- |
| 테이블 추가·변경·삭제 | 그림에서 영향을 받는 테이블과 컬럼, 해당 테이블 설명 |
| 관계 또는 키 역할 변경 | 그림의 관계선과 키 표기, 해당 테이블 설명 |
| 기본값만 변경 | 테이블 설명의 해당 컬럼 기본값 |
| 인덱스만 추가·변경·삭제 | 테이블 설명의 해당 인덱스. 고유성 변경으로 키나 관계가 바뀌면 그림도 갱신한다. |
| 스키마 변경 없음 | 스키마 변경에 따른 갱신 항목 없음 |

리뷰에서 PR의 Flyway SQL과 ERD·테이블 설명을 대조한다. 문서에 현재 테이블을 예시로 인용하는 경우에도 해당 마이그레이션과 이름·타입·키·관계가 일치하는지 확인한다.

## 참고

- [Mermaid ERD 문법](https://mermaid.js.org/syntax/entityRelationshipDiagram.html)
- [MySQL 8.4 CREATE TABLE](https://dev.mysql.com/doc/refman/8.4/en/create-table.html)
- [MySQL 8.4 외래키 제약](https://dev.mysql.com/doc/refman/8.4/en/create-table-foreign-keys.html)
- [MySQL 8.4 SHOW INDEX](https://dev.mysql.com/doc/refman/8.4/en/show-index.html)
