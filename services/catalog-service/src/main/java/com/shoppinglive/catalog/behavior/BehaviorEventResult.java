package com.shoppinglive.catalog.behavior;

/**
 * @param accepted 저장했거나 이미 저장되어 있던 기록 수
 * @param rejected 검사를 통과하지 못해 버린 기록 수
 */
public record BehaviorEventResult(int accepted, int rejected) {}
