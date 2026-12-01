package com.shoppinglive.payment.client;

import com.shoppinglive.payment.payment.entity.Payment;

public class PgClients {
    public PgClients(PgClient toss, PgClient mock2) {}

    public PgClient forProvider(PgProvider provider) {
        throw new UnsupportedOperationException();
    }

    public PgClient forPayment(Payment payment) {
        throw new UnsupportedOperationException();
    }
}
