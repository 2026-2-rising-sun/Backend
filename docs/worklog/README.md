# 작업 기록

- [2026-12-17 CommerceCore·Catalog 재설계 로컬 검증](2026-12-17-core-redesign.md)
- [2026-12-02 PG 포트와 MOCK_2 연결](2026-12-02-pg-port.md)
- [2026-12-01 Backend 6개 앱 Docker 실행 통합](2026-12-01-backend-docker.md)

- [2026-11-23 결제 재설계 서비스 소유 정리](2026-11-23-payment-service-ownership.md)
- [2026-11-22 로컬 미들웨어 통일](2026-11-22-local-middleware.md)
- [2026-11-13](2026-11-13.md)
- [2026-11-14-sku](2026-11-14-sku.md)
- [2026-11-14](2026-11-14.md)
- [2026-11-15-sku](2026-11-15-sku.md)
- [2026-11-15](2026-11-15.md)
- [2026-11-16](2026-11-16.md)
- [2026-11-17](2026-11-17.md)

- [2026-11-18 #340 구매 SKU 정리](2026-11-18-cart-sku-cleanup.md)

[진행·완료 계획](plans/README.md) · [과거 하네스 구축 근거](archive/330-document-harness/design.md)

- [2026-11-17 이벤트 YAML 별칭 PR 통합](2026-11-17-event-yaml-preview.md): #314의 최신 계약 보존·별칭 제거 상태 확인과 충돌 해결.

- [2026-11-18 #371 SKU 일반 버전 제거](2026-11-18-sku-version.md)

- [2026-11-19 통합 상품 등록](2026-11-19-product-registration.md)

- [2026-11-20 #380 CDC 현재 흐름·환불 미병합 정정](2026-11-20-cdc-refund-status.md): 최종 로컬 CDC/두 JVM 재고 근거와 한계.

- [2026-11-27 결제 결과 불명·보상 대기·승인 거절의 주문 처리](2026-11-27-core-payment-retry.md): #416~#418 Spec·결정·검증·리뷰.

- [2026-12-02 서비스별 resilience 설정 정리](2026-12-02-resilience-config.md): 설정 기준선과 검증 실행기 결과.
- [2026-12-02 PG 장애 대응 스펙](2026-12-02-pg-failover-spec.md): #400 요구사항 ID·계약·ADR 0337-6 고정, 차단 플래그 API YAML은 #454로 미룬 이유.
- [2026-12-02 CommerceCore 결제 PG(pgProvider) 전달](2026-12-02-commercecore-relay-pg-provider.md): #455 V120 백필·CHECK, 세 UPDATE 원자 갱신, checkout 503 전달, Red→Green 검증.

- [2026-12-02 PG별 서킷 브레이커](2026-12-02-pg-circuit.md): #453 서킷 적용 지점, 스케줄러 선허가, 호출부 5곳 결과, 검증과 한계.

- [2026-12-02 새 결제 PG 라우팅과 수동 차단](2026-12-02-pg-routing.md): #454 PG 선택 규칙, 재선택 조건부 UPDATE, 차단 플래그 API, 경합·뮤테이션 검증과 한계.

- [2026-12-02 PG 장애 대응 시나리오 테스트](2026-12-02-pg-failover-scenario.md): #400 토스 장애 → MOCK_2 → 회복 시나리오, 고를 PG 없음·수동 차단, 10회 반복·뮤테이션 검증과 한계.
