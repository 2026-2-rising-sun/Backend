package com.shoppinglive.catalog.image;

import java.time.Duration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** 저장한 상품 이미지를 내려준다. 주문 내역에서 이전 사진을 보여주므로 숨기거나 삭제한 상품의 사진도 조회할 수 있다. */
@RestController
public class ProductImageController {
    private final ProductImageStorage images;

    public ProductImageController(ProductImageStorage images) {
        this.images = images;
    }

    /** 같은 키의 내용은 바뀌지 않으므로 오래 캐시한다. nosniff 로 브라우저가 다른 형식으로 해석하지 못하게 한다. */
    @GetMapping("/v1/product-images/{imageKey}")
    public ResponseEntity<Resource> get(@PathVariable String imageKey) {
        Resource image = images.load(imageKey);
        return ResponseEntity.ok()
                .contentType(imageKey.endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .body(image);
    }
}
