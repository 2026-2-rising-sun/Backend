package com.shoppinglive.commercecore.sku.event;

import static org.mockito.Mockito.mock;

import com.shoppinglive.commercecore.client.catalog.ProductDisplay;
import com.shoppinglive.commercecore.sku.entity.Sku;
import com.shoppinglive.commercecore.support.ContractSamples;
import com.shoppinglive.common.outbox.EventOutbox;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SkuSnapshotContractTest {

    @Test
    @DisplayName("SKU 가격·재고·재입고 봉투를 계약 검사 표본으로 저장한다")
    void writesSkuChangeSamples() throws Exception {
        EventOutbox eventOutbox = mock(EventOutbox.class);
        SkuSnapshotOutbox outbox = new SkuSnapshotOutbox(eventOutbox);
        // 실제 흐름처럼 품절 SKU를 재입고하고 가격을 바꾼 뒤 저장한다. 버전은 변경할 때 1부터 올라간다.
        Sku sku = Sku.create(505, 501, UUID.randomUUID(), 25000, 0);
        sku.restock(3);
        sku.changePrice(23000);
        ProductDisplay product =
                new ProductDisplay(
                        505,
                        1,
                        "가을 니트",
                        null,
                        true,
                        List.of(new ProductDisplay.Option("색상", "아이보리")),
                        null,
                        null);

        outbox.recordPriceChange(sku);
        outbox.recordInventorySnapshot(sku);
        outbox.recordRestock(sku, product);

        ContractSamples.write(
                eventOutbox,
                "commerce.catalog.sku-changes.v1",
                "commerce-catalog-sku-changes.yaml",
                "SkuPriceChanged",
                "SkuInventorySnapshotChanged",
                "SkuRestocked");
    }
}
