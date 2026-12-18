package com.shoppinglive.analytics.behavior;

/**
 * @param accepted 브로커가 저장을 확인한 기록 수. 같은 요청 안의 중복도 센다
 * @param rejected 검사를 통과하지 못해 버린 기록 수
 */
public record BehaviorEventResult(int accepted, int rejected) {}
