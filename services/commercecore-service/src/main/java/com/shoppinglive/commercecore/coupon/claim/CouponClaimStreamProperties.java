package com.shoppinglive.commercecore.coupon.claim;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 쿠폰 신청 스트림 설정.
 *
 * @param consumer 소비자 그룹 안의 이 앱 이름. 재시작해도 같아야 남은 PEL을 이어서 처리한다
 * @param workerEnabled 앱 시작 때 그룹을 만들고 워커 스레드를 띄울지 여부
 * @param readBlock {@code XREADGROUP BLOCK} 시간. Redis 명령 시간 초과보다 짧아야 한다
 * @param reclaimIdle 이 시간 넘게 ACK되지 않은 메시지를 멈춘 것으로 보고 회수한다
 * @param maxDeliveries 전달 횟수가 이 값을 넘으면 dead 스트림으로 옮긴다
 */
@ConfigurationProperties("commercecore.coupon.claim-stream")
public record CouponClaimStreamProperties(
        String stream,
        String group,
        String deadStream,
        String consumer,
        boolean workerEnabled,
        Duration readBlock,
        Duration reclaimInterval,
        Duration reclaimIdle,
        int maxDeliveries) {}
