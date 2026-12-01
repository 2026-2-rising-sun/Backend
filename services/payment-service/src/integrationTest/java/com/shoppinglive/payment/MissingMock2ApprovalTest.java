package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.shoppinglive.payment.payment.service.ApprovalService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

class MissingMock2ApprovalTest extends PaymentApiTestSupport {
    @Autowired ApprovalService approvals;

    @Test
    @DisplayName("[PAY-ROUTE-03] 설정되지 않은 MOCK_2 승인은 결제와 호출 기록을 바꾸지 않는다")
    void missingConfigurationDoesNotStartApproval() throws Exception {
        String order = newOrderRef();
        create(order).andExpect(MockMvcResultMatchers.status().isCreated());
        jdbc.update("UPDATE payment SET pg_provider='MOCK_2' WHERE order_ref=?", order);
        var c =
                new ApprovalService.ApproveCommand(
                        order, BUYER, "key-" + order, order + "-1", 30000);
        assertThatThrownBy(() -> approvals.approve(c))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MOCK_2");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT status FROM payment WHERE order_ref=?",
                                String.class,
                                order))
                .isEqualTo("CREATED");
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM pg_call WHERE payment_id=(SELECT id FROM payment WHERE order_ref=?)",
                                Integer.class,
                                order))
                .isZero();
    }
}
