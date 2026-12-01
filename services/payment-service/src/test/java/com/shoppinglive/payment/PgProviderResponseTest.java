package com.shoppinglive.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.shoppinglive.payment.payment.dto.CheckoutResponse;
import com.shoppinglive.payment.payment.dto.CreatePaymentResponse;
import com.shoppinglive.payment.payment.dto.PaymentResponse;
import com.shoppinglive.payment.payment.entity.Payment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PgProviderResponseTest {
    @Test
    @DisplayName("[PAY-ROUTE-04] 생성·결제창·조회 응답은 저장된 PG를 제공한다")
    void responsesExposeStoredProvider() throws ReflectiveOperationException {
        Payment payment = mock(Payment.class);
        when(payment.getPgProvider()).thenReturn("MOCK_2");
        for (Object response :
                new Object[] {
                    CreatePaymentResponse.from(payment),
                    CheckoutResponse.from(payment),
                    PaymentResponse.from(payment)
                }) {
            assertThat(response.getClass().getRecordComponents())
                    .extracting(component -> component.getName())
                    .contains("pgProvider");
            assertThat(response.getClass().getMethod("pgProvider").invoke(response))
                    .isEqualTo(payment.getPgProvider());
        }
    }
}
