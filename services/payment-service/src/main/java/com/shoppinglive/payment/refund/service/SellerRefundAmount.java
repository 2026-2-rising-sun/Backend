package com.shoppinglive.payment.refund.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.payment.payment.entity.PaymentSellerAmount;
import java.util.ArrayList;
import java.util.List;

/**
 * 환불 요청 안의 판매자별 금액. 판매자 ID로 온 요청과 판매자 주문 번호로 온 이전 요청을 같은 기준으로 계산한다.
 *
 * @param sellerId 결제에 없는 판매자 주문 번호로 온 요청이면 null
 * @param sellerOrderNumber 이전 형식으로 만든 결제가 아니면 null
 */
public record SellerRefundAmount(String sellerId, String sellerOrderNumber, long amount) {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 저장된 요청 원문에서 읽는다. 0원 줄은 결제의 판매자별 금액에 없을 수 있어 뺀다(REF-EXEC-05). */
    public static List<SellerRefundAmount> read(
            String requestPayload, List<PaymentSellerAmount> paidAmounts) {
        JsonNode items;
        try {
            items = JSON.readTree(requestPayload).path("items");
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        List<SellerRefundAmount> amounts = new ArrayList<>();
        for (JsonNode item : items) {
            long amount = item.path("amount").longValue();
            if (amount > 0) {
                amounts.add(
                        of(
                                item.path("sellerId").textValue(),
                                item.path("sellerOrderNumber").textValue(),
                                amount,
                                paidAmounts));
            }
        }
        return amounts;
    }

    private static SellerRefundAmount of(
            String sellerId,
            String sellerOrderNumber,
            long amount,
            List<PaymentSellerAmount> paidAmounts) {
        for (PaymentSellerAmount paid : paidAmounts) {
            boolean sameSeller =
                    sellerId != null
                            ? sellerId.equals(paid.getSellerId())
                            : sellerOrderNumber.equals(paid.getSellerOrderNumber());
            if (sameSeller) {
                return new SellerRefundAmount(
                        paid.getSellerId(), paid.getSellerOrderNumber(), amount);
            }
        }
        return new SellerRefundAmount(sellerId, sellerOrderNumber, amount);
    }
}
