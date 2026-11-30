package com.shoppinglive.commercecore.payment.relay;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.order.entity.PaymentDeliveryRequest;
import com.shoppinglive.commercecore.order.service.OrderTimeSource;
import com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.Approval;
import com.shoppinglive.common.core.*;
import jakarta.persistence.EntityManager;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

@Repository
@RequiredArgsConstructor
public class PaymentDeliveryStore {
    private final EntityManager entities;
    private final ObjectMapper mapper;
    private final OrderTimeSource time;

    @Transactional(propagation = Propagation.MANDATORY)
    public Delivery create(
            String kind,
            Long orderId,
            Long groupId,
            String number,
            long amount,
            String key,
            Long paymentId,
            Object command) {
        if (!"PREPARE".equals(kind) && !"APPROVAL".equals(kind))
            throw new IllegalArgumentException("지원하지 않는 중계 종류입니다.");
        var delivery =
                new PaymentDeliveryRequest(
                        UUID.randomUUID().toString(),
                        kind,
                        orderId,
                        groupId,
                        number,
                        amount,
                        key,
                        paymentId,
                        json(command),
                        time.now());
        entities.persist(delivery);
        return Delivery.fromNewRequest(delivery);
    }

    public Delivery findMatchingApproval(Long groupId, String key, Approval command) {
        var matches =
                deliveries(
                                "where d.paymentGroupId=:groupId and d.kind='APPROVAL' and d.requestKey=:key")
                        .setParameter("groupId", groupId)
                        .setParameter("key", key)
                        .getResultList();
        if (matches.isEmpty()) return null;
        var prior = matches.getFirst();
        if (!Objects.equals(readTree(json(command)), readTree(prior.command()))) {
            if ("FAILED".equals(prior.status())) {
                throw new BusinessException(
                        ErrorCode.CONFLICT, "거절된 승인 시도의 키입니다. 재결제는 새 X-Idempotency-Key로 요청해 주세요.");
            }
            throw new BusinessException(ErrorCode.CONFLICT, "기존 중계 요청과 입력이 다릅니다.");
        }
        return prior;
    }

    boolean hasApprovalBlockingNewAttempt(long groupId) {
        return entities.createQuery(
                        """
                        select count(d) > 0 from PaymentDeliveryRequest d
                        where d.paymentGroupId = :groupId and d.kind = 'APPROVAL' and d.status <> 'FAILED'
                        """,
                        Boolean.class)
                .setParameter("groupId", groupId)
                .getSingleResult();
    }

    public Delivery findDelivery(Long groupId, String kind) {
        var latest =
                deliveries("where d.paymentGroupId=:groupId and d.kind=:kind order by d.id desc")
                        .setParameter("groupId", groupId)
                        .setParameter("kind", kind)
                        .setMaxResults(1)
                        .getResultList();
        if (latest.isEmpty()) return null;
        return latest.getFirst();
    }

    public Delivery get(String requestId) {
        var stored =
                deliveries("where d.requestId=:requestId")
                        .setParameter("requestId", requestId)
                        .getResultList();
        if (stored.isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "저장된 전달 요청이 없습니다.");
        }
        return stored.getFirst();
    }

    private jakarta.persistence.TypedQuery<Delivery> deliveries(String where) {
        return entities.createQuery(
                """
            select d.id, d.requestId, d.kind, d.requestKey, d.command, d.result, d.status
            from PaymentDeliveryRequest d
            """
                        + where,
                Delivery.class);
    }

    public List<Delivery> findDueDeliveries() {
        return deliveries(
                        "where d.kind in ('PREPARE','APPROVAL') and d.status in ('PROCESSING','UNKNOWN') and d.nextActionAt<=instant order by d.nextActionAt, d.id")
                .setMaxResults(100)
                .getResultList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(Delivery d, Object result, String status) {
        // 확정 결과를 늦게 도착한 PROCESSING/UNKNOWN 응답으로 덮어쓰지 않는다.
        entities.createQuery(
                        "update PaymentDeliveryRequest SET result=:result,status=:status,nextActionAt=:nextAction WHERE id=:id AND status IN ('PROCESSING','UNKNOWN')")
                .setParameter("result", json(result))
                .setParameter("status", status)
                .setParameter("nextAction", time.now().plusSeconds(1))
                .setParameter("id", d.id())
                .executeUpdate();
    }

    @Transactional
    public void delay(Delivery d) {
        entities.createQuery(
                        "update PaymentDeliveryRequest SET nextActionAt=:nextAction WHERE id=:id")
                .setParameter("nextAction", time.now().plusSeconds(1))
                .setParameter("id", d.id())
                .executeUpdate();
    }

    private com.fasterxml.jackson.databind.JsonNode readTree(String value) {
        try {
            return mapper.readTree(value);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    public String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("전달 DTO 직렬화 실패", e);
        }
    }

    public <T> T read(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (Exception e) {
            throw new IllegalArgumentException("전달 DTO 역직렬화 실패", e);
        }
    }

    public record Delivery(
            Long id,
            String requestId,
            String kind,
            String requestKey,
            String command,
            String result,
            String status) {
        private static Delivery fromNewRequest(PaymentDeliveryRequest row) {
            return new Delivery(
                    row.getId(),
                    row.getRequestId(),
                    row.getKind(),
                    row.getRequestKey(),
                    row.getCommand(),
                    null,
                    row.getStatus());
        }

        public boolean terminal() {
            return "SUCCESS".equals(status) || "FAILED".equals(status) || "TIMEOUT".equals(status);
        }
    }
}
