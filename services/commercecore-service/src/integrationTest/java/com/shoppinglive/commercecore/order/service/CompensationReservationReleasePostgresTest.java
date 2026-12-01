package com.shoppinglive.commercecore.order.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.shoppinglive.commercecore.order.dto.CreateOrderSheetRequest.Item;
import com.shoppinglive.commercecore.payment.relay.PaymentRelayContract.Created;
import com.shoppinglive.commercecore.payment.relay.RelayOrderRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CompensationReservationReleasePostgresTest extends RefundResultPostgresSupport {

    @Test
    @DisplayName("두 번째 SKU의 예약이 부족하면 첫 SKU를 품절로 유지하고 복구 후 한 번만 해제한다")
    void preservesFirstSkuUntilSecondSkuCanBeReleased() throws Exception {
        verifyCompensationAfterRepair(
                () -> jdbc.update("UPDATE sku SET reserved=0 WHERE id=502"),
                () -> jdbc.update("UPDATE sku SET reserved=1 WHERE id=502"));
    }

    @Test
    @DisplayName("쿠폰이 예약 상태가 아니면 두 SKU의 예약을 유지하고 복구 후 한 번만 해제한다")
    void preservesSkuReservationsUntilCouponCanBeReleased() throws Exception {
        verifyCompensationAfterRepair(
                () -> setCouponStatus("USED"), () -> setCouponStatus("RESERVED"));
    }

    private void setCouponStatus(String status) {
        jdbc.update(
                "UPDATE member_coupon SET status=? WHERE member_id=? AND coupon_id=?",
                status,
                MEMBER_A,
                COUPON);
    }

    private void verifyCompensationAfterRepair(
            Runnable breakReservation, Runnable repairReservation) throws Exception {
        String groupNumber = prepareTwoSkuOrder();
        long groupId = paymentGroupId(groupNumber);
        var approval = acceptApproval(groupNumber);
        relay.recordDeliveryForRetry(approval, Map.of("code", "UNKNOWN"), "UNKNOWN");
        jdbc.update(
                "UPDATE payment_group SET processing_expires_at=CURRENT_TIMESTAMP-INTERVAL '1 second' WHERE id=?",
                groupId);

        breakReservation.run();
        Inventory firstReserved = inventory(501);
        Inventory secondBeforeCompensation = inventory(502);
        assertThat(firstReserved.available()).isZero();
        assertThat(firstReserved.reserved()).isEqualTo(20);
        assertThat(firstSkuStatusEvents()).containsExactly("SOLD_OUT");

        assertThat(lifecycle.processPaymentDeadlineIfDue(groupId)).isTrue();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("COMPENSATION_PENDING");
        assertThat(inventory(501)).isEqualTo(firstReserved);
        assertThat(inventory(502)).isEqualTo(secondBeforeCompensation);
        assertThat(firstSkuStatusEvents()).containsExactly("SOLD_OUT");
        assertThat(groups.findById(groupId).orElseThrow().compensationReservationsReleased())
                .isFalse();

        repairReservation.run();
        var completed =
                refundResultEvent(
                        latestRefundRequestId(groupNumber),
                        "SUCCEEDED",
                        1,
                        UUID.randomUUID().toString());
        assertThat(applyRefundResult(completed)).isTrue();
        assertThat(applyRefundResult(completed)).isFalse();
        assertThat(paymentGroupStatus(groupNumber)).isEqualTo("CANCELLED");
        assertThat(groups.findById(groupId).orElseThrow().compensationReservationsReleased())
                .isTrue();
        assertFullyReleased(501, firstReserved);
        assertFullyReleased(502, secondBeforeCompensation);
        assertThat(firstSkuStatusEvents()).containsExactly("SOLD_OUT", "ON_SALE");
        assertThat(couponStatus()).isEqualTo("AVAILABLE");
    }

    private String prepareTwoSkuOrder() {
        String groupNumber =
                relay.create(
                                MEMBER_A,
                                UUID.randomUUID().toString(),
                                new RelayOrderRequest(
                                        List.of(new Item(501L, 20), new Item(502L, 1)),
                                        null,
                                        "구매자",
                                        "01012345678",
                                        81_000L,
                                        COUPON,
                                        501L))
                        .number();
        var state = relay.state(MEMBER_A, groupNumber);
        relay.recordPreparedPayment(
                deliveries.findDelivery(paymentGroupId(groupNumber), "PREPARE"),
                new Created(
                        PAYMENT_ID,
                        "CREATED",
                        groupNumber + "-1",
                        "TOSS",
                        state.amount(),
                        state.expiresAt()));
        return groupNumber;
    }

    private record Inventory(
            int available, int reserved, long inventoryVersion, long snapshotVersion) {}

    private void assertFullyReleased(long skuId, Inventory before) {
        assertThat(inventory(skuId))
                .isEqualTo(
                        new Inventory(
                                20,
                                0,
                                before.inventoryVersion() + 1,
                                before.snapshotVersion() + 1));
    }

    private Inventory inventory(long skuId) {
        return jdbc.queryForObject(
                "SELECT available,reserved,inventory_version,snapshot_version FROM sku WHERE id=?",
                (row, index) ->
                        new Inventory(row.getInt(1), row.getInt(2), row.getLong(3), row.getLong(4)),
                skuId);
    }

    private List<String> firstSkuStatusEvents() {
        return jdbc.queryForList(
                """
                SELECT payload::jsonb -> 'payload' ->> 'status' FROM event_outbox
                WHERE topic='commerce.sales-info.v1' AND message_key='501' AND event_type='SalesStatusChanged'
                ORDER BY id
                """,
                String.class);
    }
}
