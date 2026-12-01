# 2026-12-02 서비스별 resilience 설정 정리 (#456)

- 기준: `origin/dev` 0c47d8d5. Catalog의 `commercecoreSales` 설정을 서비스 application.yml로 옮기고 CommerceCore의 미사용 의존성과 두 복사본을 제거했다.
- 기준선: 변경 전 Spring 설정 바인딩 테스트 1건 통과 후 커밋했다. 변경 후에도 같은 테스트가 통과했고 테스트 diff는 없다. 리뷰에서 효과 없는 retry 배율 설정을 제거했으며 지수 백오프는 활성화되지 않아 지연은 매번 200ms다. 제거 후 `./gradlew :services:catalog-service:test --tests '*ResilienceConfigurationTest' --rerun-tasks`는 1건 통과·스킵 0건이다.
- 헬스: Catalog의 기본 설정에는 `management.health.circuitbreakers.enabled`가 없고, 해당 값이 없을 때 등록 플래그 true와 false 양쪽 모두 서킷 인디케이터 빈이 생성되지 않음을 Spring 컨텍스트 실험으로 확인했다. 기본 health는 health만 노출하고 세부·구성요소 표시를 감추며 readiness는 readinessState와 db만 포함한다. 외부 설정으로 인디케이터를 켠 환경은 제거된 인스턴스 등록 플래그의 영향을 받을 수 있다.
- 검증 환경: 격리된 PostgreSQL 16, Kafka 4, Elasticsearch 8.18.8과 Nori, Java 21. `scripts/check.sh --base origin/dev --external`은 종료 2(`incomplete`): Catalog·CommerceCore build의 테스트 605건, PostgreSQL 276건, Elasticsearch 34건 모두 실패·스킵 0건이고 각 Gradle 명령 종료 0이다. 실행기가 Elasticsearch 테스트 작업명을 결과 수집 정규식에서 빠뜨려 실행 결과를 인식하지 못했다. 문서·이벤트 검사도 통과했다.
- 실행기 결과 수집 정규식에 Elasticsearch 작업을 추가했다. 회귀 테스트는 수정 전 `incomplete != passed` 단언 실패를 확인했고 수정 후 하네스 테스트 27건이 통과했다. API·이벤트 계약 변경은 없다. 수정 후 동일 전체 검사는 종료 0, 실패·스킵 0건으로 통과했다.
