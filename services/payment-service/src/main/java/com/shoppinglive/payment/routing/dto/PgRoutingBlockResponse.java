package com.shoppinglive.payment.routing.dto;

import com.shoppinglive.payment.client.PgProvider;
import java.time.Instant;

/** 바꾼 적 없는 PG는 blocked=false, updatedAt=null이다. */
public record PgRoutingBlockResponse(PgProvider pgProvider, boolean blocked, Instant updatedAt) {}
