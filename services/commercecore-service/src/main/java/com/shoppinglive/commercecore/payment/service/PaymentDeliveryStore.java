package com.shoppinglive.commercecore.payment.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.commercecore.order.entity.PaymentDeliveryRequest;
import com.shoppinglive.commercecore.order.service.OrderTimeSource;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.entity.*;
import com.shoppinglive.common.core.*;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.*;

@Repository
public class PaymentDeliveryStore {
    private final EntityManager entities;
    private final ObjectMapper mapper;
    private final OrderTimeSource time;

    public PaymentDeliveryStore(EntityManager entities, ObjectMapper mapper, OrderTimeSource time) {
        this.entities = entities;
        this.mapper = mapper;
        this.time = time;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Delivery relay(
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
        var existing = stored(groupId, kind);
        String payload = json(command);
        if (existing != null) {
            if (!Objects.equals(key, existing.getRequestKey())
                    || !Objects.equals(readTree(payload), readTree(existing.getCommand())))
                throw new BusinessException(ErrorCode.CONFLICT, "기존 중계 요청과 입력이 다릅니다.");
            return get(existing.getRequestId());
        }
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
                        payload,
                        time.now());
        entities.persist(delivery);
        return Delivery.from(delivery);
    }

    private PaymentDeliveryRequest stored(Long groupId, String kind) {
        return entities
                .createQuery(
                        "from PaymentDeliveryRequest d where d.paymentGroupId=:groupId and d.kind=:kind",
                        PaymentDeliveryRequest.class)
                .setParameter("groupId", groupId)
                .setParameter("kind", kind)
                .getResultList()
                .stream()
                .findFirst()
                .orElse(null);
    }

    public Delivery relay(Long groupId, String kind) {
        return deliveries("where d.paymentGroupId=:groupId and d.kind=:kind")
                .setParameter("groupId", groupId)
                .setParameter("kind", kind)
                .getResultList()
                .stream()
                .findFirst()
                .orElse(null);
    }

    private jakarta.persistence.TypedQuery<Delivery> deliveries(String where) {
        return entities.createQuery(
                """
            select new com.shoppinglive.commercecore.payment.service.PaymentDeliveryStore$Delivery(d.id,d.requestId,d.kind,d.command,d.result,d.status)
            from PaymentDeliveryRequest d
            """
                        + where,
                Delivery.class);
    }

    public List<Delivery> relayDue() {
        return deliveries(
                        "where d.kind in ('PREPARE','APPROVAL') and d.status in ('PROCESSING','UNKNOWN') and d.nextActionAt<=instant order by d.id")
                .setMaxResults(100)
                .getResultList();
    }

    public Delivery get(String requestId) {
        return deliveries("where d.requestId=:requestId")
                .setParameter("requestId", requestId)
                .getResultList()
                .stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT, "저장된 전달 요청이 없습니다."));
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
            long id, String requestId, String kind, String command, String result, String status) {
        private static Delivery from(PaymentDeliveryRequest row) {
            return new Delivery(
                    row.getId(),
                    row.getRequestId(),
                    row.getKind(),
                    row.getCommand(),
                    row.getResult(),
                    row.getStatus());
        }

        public boolean terminal() {
            return "SUCCESS".equals(status) || "FAILED".equals(status) || "TIMEOUT".equals(status);
        }
    }
}
