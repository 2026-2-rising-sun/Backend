package com.shoppinglive.catalog.product.service;

import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;

/** 등록과 수정에 똑같이 적용하는 문구 규칙. 앞뒤 공백을 뺀 길이로 검사하고 PostgreSQL이 저장하지 못하는 NUL 문자를 거절한다. */
final class ProductText {
    private ProductText() {}

    static String name(String value) {
        return require(value, 100, "상품명");
    }

    static String description(String value) {
        return require(value, 2000, "상품 설명");
    }

    /** 공백이면 null이다. */
    static String brandName(String value) {
        if (value == null || value.isBlank()) return null;
        return require(value, 80, "브랜드명");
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
        if (stripped.indexOf('\0') >= 0) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, label + "에 사용할 수 없는 문자가 있습니다.");
        }
        return stripped;
    }
}
