package com.shoppinglive.commercecore.order.client.payment;

/** message는 Payment가 거절 사유를 보냈을 때만 있다. */
public record ApprovalResult(Outcome outcome, String message) {
    public enum Outcome {
        APPROVED,
        /** 결제되지 않은 것이 확실하다. */
        DECLINED,
        /** 결제됐을 수 있으므로 다시 확인해야 한다. */
        UNKNOWN
    }

    static ApprovalResult approved() {
        return new ApprovalResult(Outcome.APPROVED, null);
    }

    static ApprovalResult declined(String message) {
        return new ApprovalResult(Outcome.DECLINED, message);
    }

    static ApprovalResult unknown() {
        return new ApprovalResult(Outcome.UNKNOWN, null);
    }
}
