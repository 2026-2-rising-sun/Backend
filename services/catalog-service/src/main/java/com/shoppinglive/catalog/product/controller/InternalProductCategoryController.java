package com.shoppinglive.catalog.product.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository;
import com.shoppinglive.catalog.product.repository.ManagedProductRepository.CategoryRow;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** ClickHouse가 상품 분류를 주기적으로 읽는다. 공통 응답으로 감싸면 읽지 못하므로 한 줄에 JSON 하나씩 보낸다. */
@RestController
public class InternalProductCategoryController {
    private final ManagedProductRepository products;
    private final ObjectMapper json;

    public InternalProductCategoryController(ManagedProductRepository products, ObjectMapper json) {
        this.products = products;
        this.json = json;
    }

    @GetMapping(
            value = "/v1/internal/product-categories",
            produces = MediaType.APPLICATION_NDJSON_VALUE)
    public String findAll() throws JsonProcessingException {
        StringBuilder lines = new StringBuilder();
        for (CategoryRow row : products.findCategories()) {
            lines.append(json.writeValueAsString(row)).append('\n');
        }
        return lines.toString();
    }
}
