package com.shoppinglive.catalog.experiment;

/**
 * 문구 실험 배정 결과.
 *
 * @param group A 는 지금 문구, B 는 바꾼 문구
 */
public record CopyAssignmentResponse(String experimentKey, CopyExperimentAssigner.Group group) {}
