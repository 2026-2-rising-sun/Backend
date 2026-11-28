package com.shoppinglive.commercecore.order.service;

import com.shoppinglive.commercecore.order.entity.Order;
import com.shoppinglive.commercecore.order.exception.OrderCannotBeCancelledException;
import com.shoppinglive.commercecore.order.exception.OrderNotFoundException;
import com.shoppinglive.commercecore.order.repository.OrderJpaRepository;
import com.shoppinglive.commercecore.sku.service.SkuService;
import com.shoppinglive.common.core.BusinessException;
import com.shoppinglive.common.core.ErrorCode;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 주문 도메인 유스케이스 서비스.
 *
 * <p>조회(주문 3) · 취소(주문 4). 생성·만료는 각 전용 서비스와 스케줄러에서 처리한다.
 */
@Service
public class OrderService {

    private final OrderJpaRepository orderRepository;
    private final SkuService skus;
    private final PaymentGroupService groups;

    public OrderService(
            OrderJpaRepository orderRepository, SkuService skus, PaymentGroupService groups) {
        this.orderRepository = orderRepository;
        this.skus = skus;
        this.groups = groups;
    }

    @Transactional(readOnly = true)
    public Page<Order> history(String memberId, int page, int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new BusinessException(
                    ErrorCode.INVALID_REQUEST, "page >= 0, size 1~100 이어야 합니다.");
        }
        return orderRepository.findByMemberId(
                memberId,
                PageRequest.of(
                        page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
    }

    /**
     * 회원의 주문을 조회한다. 결제 그룹이 있으면 기한을 처리한 뒤 주문을 다시 읽는다.
     *
     * <p>주문이 없거나 다른 회원의 주문이면 같은 404를 반환한다.
     */
    public Order loadOrderAfterDeadlineCheck(String orderNumber, String memberId) {
        Order order =
                orderRepository
                        .findByOrderNumberAndMemberId(orderNumber, memberId)
                        .orElseThrow(
                                () -> new OrderNotFoundException("주문을 찾을 수 없습니다: " + orderNumber));
        if (order.getPaymentGroup() != null) {
            groups.processPaymentDeadlineIfDue(order.getPaymentGroup().getId());
            return orderRepository
                    .findByOrderNumberAndMemberId(orderNumber, memberId)
                    .orElseThrow();
        }
        return order;
    }

    /**
     * 묶음에 속한 단일 항목은 묶음 단위로 취소한다. 여러 항목 중 하나만 취소할 수는 없다. 묶음이 없는 이전 주문은 상태 전이에 성공한 경우에만 예약 재고를 돌려준다.
     */
    @Transactional
    public void cancelBeforePayment(String orderNumber, String memberId) {
        Order order =
                orderRepository
                        .findByOrderNumberAndMemberId(orderNumber, memberId)
                        .orElseThrow(
                                () -> new OrderNotFoundException("주문을 찾을 수 없습니다: " + orderNumber));

        if (order.getPaymentGroup() != null) {
            if (orderRepository
                            .findByPaymentGroupIdOrderByIdAsc(order.getPaymentGroup().getId())
                            .size()
                    != 1) {
                throw new OrderCannotBeCancelledException(orderNumber);
            }
            groups.cancel(memberId, order.getPaymentGroup().getGroupNumber());
            return;
        }
        int cancelled = orderRepository.cancelOrder(order.getId());
        if (cancelled == 0) {
            throw new OrderCannotBeCancelledException(orderNumber);
        }

        skus.release(order.getTradeSkuId(), order.getQuantity());
    }
}
