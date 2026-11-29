package com.shoppinglive.live.analytics.dto;

import com.shoppinglive.live.analytics.entity.InteractionType;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record InteractionInput(
        @NotNull UUID viewerId, @NotNull InteractionType type, Long productId, Long promotionId) {}
