package com.shoppinglive.catalog.image;

import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 상품 이미지 저장 설정 ({@code catalog.image.*}).
 *
 * @param dir 저장 폴더
 * @param publicBaseUrl 이미지 키 앞에 붙이는 공개 주소 (끝 슬래시 없이)
 */
@ConfigurationProperties("catalog.image")
public record ProductImageProperties(Path dir, String publicBaseUrl) {}
