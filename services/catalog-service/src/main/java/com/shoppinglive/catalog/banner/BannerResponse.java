package com.shoppinglive.catalog.banner;

import java.util.List;

/**
 * 지금 걸린 배너 한 장. 같은 배너가 여러 자리에 걸리면 자리마다 한 건씩 온다.
 *
 * @param bannerId 행동 로그(노출, 클릭)에 그대로 싣는 고정 ID
 * @param slot 배너 자리. HOME_HERO, HOME_BRAND_TOP, HOME_BRAND_BOTTOM
 * @param displayOrder 같은 자리 안의 순서. 작을수록 먼저
 * @param eyebrow 제목 앞 작은 문구
 * @param headline 제목. 원소 하나가 화면의 한 줄이다
 * @param tags 해시태그. 없으면 빈 목록
 * @param art 그림 대신 쓰는 이모지. 없으면 빈 목록
 * @param linkUrl 누르면 가는 화면 경로
 * @param tone 화면이 정한 바탕색 이름
 */
public record BannerResponse(
        String bannerId,
        String slot,
        int displayOrder,
        String eyebrow,
        List<String> headline,
        String description,
        List<String> tags,
        List<String> art,
        String imageUrl,
        String linkUrl,
        String ctaLabel,
        String tone) {}
