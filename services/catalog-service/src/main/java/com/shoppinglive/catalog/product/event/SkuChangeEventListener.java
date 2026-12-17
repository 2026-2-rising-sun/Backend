package com.shoppinglive.catalog.product.event;

import com.shoppinglive.catalog.product.service.SkuChangeService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Core에서 바뀐 가격과 재고를 Catalog에 등록한 상품에 반영한다. */
@Component
public class SkuChangeEventListener {
    private final SkuChangeService changes;

    public SkuChangeEventListener(SkuChangeService changes) {
        this.changes = changes;
    }

    @KafkaListener(topics = SkuChangeEventMessage.TOPIC)
    public void consume(ConsumerRecord<String, String> record) {
        SkuChangeEventMessage.parse(record.key(), record.value()).ifPresent(this::apply);
    }

    private void apply(SkuChangeEventMessage change) {
        switch (change.type()) {
            case PRICE -> changes.applyPrice(change.skuId(), change.value());
            case STOCK -> changes.applyStock(change.skuId(), Math.toIntExact(change.value()));
        }
    }
}
