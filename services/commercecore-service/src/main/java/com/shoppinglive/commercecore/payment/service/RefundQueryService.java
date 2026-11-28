package com.shoppinglive.commercecore.payment.service;

import com.shoppinglive.commercecore.order.entity.PaymentGroup;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.order.repository.PaymentGroupRepository;
import com.shoppinglive.commercecore.payment.dto.*;
import com.shoppinglive.commercecore.payment.entity.RefundStatus;
import com.shoppinglive.commercecore.payment.repository.RefundQueryRepository;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RefundQueryService {
    private final PaymentGroupRepository groups;
    private final OrderJpaRepository orders;
    private final RefundQueryRepository repository;

    @Autowired
    public RefundQueryService(
            PaymentGroupRepository groups,
            OrderJpaRepository orders,
            RefundQueryRepository repository) {
        this.groups = groups;
        this.orders = orders;
        this.repository = repository;
    }

    public List<RefundableTarget> refundableTargets(String memberId, String groupNumber) {
        PaymentGroup group = ownedGroup(memberId, groupNumber);
        if (group.isOrderSheet()) return repository.sheetTargets(group);
        // 이전 정책 주문은 Payment 결과를 조회하지 않고 환불 불가 사유만 돌려준다.
        Set<Long> requestedIds = new HashSet<>(repository.requestedOrderIds(group.getId()));
        return orders.findByPaymentGroupIdOrderByIdAsc(group.getId()).stream()
                .map(
                        order ->
                                RefundableTarget.forLegacyOrder(
                                        order, requestedIds.contains(order.getId())))
                .toList();
    }

    private PaymentGroup ownedGroup(String memberId, String groupNumber) {
        return groups.findByGroupNumberAndMemberId(groupNumber, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "결제 묶음을 찾을 수 없습니다."));
    }

    @Transactional(readOnly = true)
    public List<RefundView> list(String memberId, String groupNumber) {
        PaymentGroup group = ownedGroup(memberId, groupNumber);
        List<RefundRequestRow> requests = repository.requests(group.getId());
        if (requests.isEmpty()) return List.of();
        Map<Long, List<RefundTarget>> targetsByRequestId =
                repository.targetsForGroup(group.getId());
        Map<Long, Long> refundedAmountByGroupId =
                repository.cumulativeAmounts(List.of(group.getId()));
        return requests.stream()
                .map(
                        request ->
                                refundView(
                                        request,
                                        groupNumber,
                                        targetsByRequestId.getOrDefault(request.id(), List.of()),
                                        refundedAmountByGroupId.getOrDefault(
                                                request.groupId(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public RefundView get(String memberId, String groupNumber, long requestId) {
        PaymentGroup group = ownedGroup(memberId, groupNumber);
        return load(repository.ownedRequest(requestId, group.getId(), memberId), groupNumber);
    }

    @Transactional(readOnly = true)
    public List<SellerRefundView> listSeller(String sellerId, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw invalid("page는 0 이상, size는 1~100이어야 합니다.");
        }
        List<RefundRequestRow> requests =
                repository.sellerRequests(sellerId, size, (long) page * size);
        if (requests.isEmpty()) return List.of();
        List<Long> refundRequestIds = requests.stream().map(RefundRequestRow::id).toList();
        List<Long> groupIds = requests.stream().map(RefundRequestRow::groupId).distinct().toList();
        Map<Long, List<RefundTarget>> targetsByRequestId =
                repository.sellerTargetsByRequestIds(refundRequestIds, sellerId);
        Map<Long, Long> refundedAmountByGroupId =
                repository.sellerCumulativeAmounts(groupIds, sellerId);
        return requests.stream()
                .map(
                        request ->
                                sellerView(
                                        request,
                                        targetsByRequestId.getOrDefault(request.id(), List.of()),
                                        refundedAmountByGroupId.getOrDefault(
                                                request.groupId(), 0L)))
                .toList();
    }

    @Transactional(readOnly = true)
    public SellerRefundView getSeller(String sellerId, long requestId) {
        RefundRequestRow request = repository.sellerRequest(requestId, sellerId);
        if (request == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "환불 요청을 찾을 수 없습니다.");
        }
        List<RefundTarget> targets = repository.sellerTargets(requestId, sellerId);
        long cumulativeRefundAmount =
                repository.sellerCumulativeAmount(request.groupId(), sellerId);
        return sellerView(request, targets, cumulativeRefundAmount);
    }

    RefundView load(long userRefundRequestId, String groupNumber) {
        return load(repository.request(userRefundRequestId), groupNumber);
    }

    private RefundView load(RefundRequestRow request, String groupNumber) {
        if (request == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "환불 요청을 찾을 수 없습니다.");
        }
        long cumulativeRefundAmount = repository.cumulativeAmount(request.groupId());
        List<RefundTarget> targets = repository.findTargetsByRefundRequestId(request.id());
        return refundView(request, groupNumber, targets, cumulativeRefundAmount);
    }

    private RefundView refundView(
            RefundRequestRow request,
            String groupNumber,
            List<RefundTarget> targets,
            long cumulativeRefundAmount) {
        return new RefundView(
                request.id(),
                groupNumber,
                request.amount(),
                cumulativeRefundAmount,
                request.status(),
                request.requestedAt(),
                request.resolvedAt(),
                targets,
                recoveryView(request),
                request.kafkaRequestId());
    }

    private SellerRefundView sellerView(
            RefundRequestRow request, List<RefundTarget> targets, long cumulativeRefundAmount) {
        long sellerAmount = 0;
        try {
            for (RefundTarget target : targets) {
                sellerAmount = Math.addExact(sellerAmount, target.refundAmount());
            }
        } catch (ArithmeticException overflow) {
            throw new BusinessException(ErrorCode.CONFLICT, "환불 금액 범위를 초과했습니다.");
        }
        return new SellerRefundView(
                request.id(),
                sellerAmount,
                cumulativeRefundAmount,
                request.status(),
                request.requestedAt(),
                request.resolvedAt(),
                targets,
                recoveryView(request));
    }

    private static RefundRecoveryView recoveryView(RefundRequestRow request) {
        if (request.kafkaRequestId() != null
                || request.status() == RefundStatus.SUCCESS
                || request.status() == RefundStatus.FAILED) {
            return null;
        }
        return new RefundRecoveryView(
                request.retryCount(), request.retryCount() == 3, request.nextActionAt());
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.INVALID_REQUEST, message);
    }
}
