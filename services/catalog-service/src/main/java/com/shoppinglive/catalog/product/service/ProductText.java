package com.shoppinglive.catalog.product.service;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;

/** 등록과 수정에 똑같이 적용하는 문구 길이 규칙. 앞뒤 공백을 뺀 길이로 검사한다. */
final class ProductText {
    private ProductText() {}

    static String name(String value) {
        return require(value, 100, "상품명");
    }

    static String description(String value) {
        return require(value, 2000, "상품 설명");
    }

    static String optionValue(String value) {
        return require(value, 255, "옵션 값");
    }

    private static String require(String value, int maxLength, String label) {
        String stripped = value.strip();
        if (stripped.isEmpty() || stripped.length() > maxLength) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, label + "은(는) 1~" + maxLength + "자여야 합니다.");
        }
        return stripped;
    }
}
