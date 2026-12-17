package com.shoppinglive.notification.sales.service;

import com.shoppinglive.notification.inbox.repository.NewNotification;
import com.shoppinglive.notification.inbox.repository.NotificationWriteRepository;
import com.shoppinglive.notification.sales.repository.RestockAlertRepository;
import com.shoppinglive.notification.sales.repository.RestockAlertRepository.Subscription;
import com.shoppinglive.notification.subscription.dto.AlertSubscriptionPage;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 재입고 알림 신청·해제와 발송. */
@Service
public class RestockAlertService {

    private final RestockAlertRepository alerts;
    private final NotificationWriteRepository notifications;

    public RestockAlertService(
            RestockAlertRepository alerts, NotificationWriteRepository notifications) {
        this.alerts = alerts;
        this.notifications = notifications;
    }

    public boolean subscribed(String memberId, long targetId) {
        return alerts.exists(memberId, targetId);
    }

    public AlertSubscriptionPage list(String memberId, String cursor, Integer size) {
        int pageSize = AlertSubscriptionPage.pageSize(size);
        return AlertSubscriptionPage.of(
                alerts.list(memberId, AlertSubscriptionPage.cursor(cursor), pageSize + 1),
                pageSize);
    }

    /** 재입고 알림을 신청한다. 이미 신청했다면 그대로 성공이다. 품절 여부는 확인하지 않는다. */
    public void register(String memberId, long skuId, long productId) {
        alerts.register(memberId, skuId, productId);
    }

    /** 신청을 해제한다. 신청한 적이 없어도 그대로 성공이다. */
    public void unregister(String memberId, long skuId) {
        alerts.unregister(memberId, skuId);
    }

    /** 신청자에게 재입고 알림을 만들고 신청을 지운다. 알림은 신청마다 한 번만 보낸다. */
    @Transactional
    public void notifySubscribers(long skuId, NewNotification notification) {
        List<Subscription> subscriptions =
                alerts.findSubscriptions(skuId, notification.occurredAt());
        notifications.createAll(
                notification, subscriptions.stream().map(Subscription::memberId).toList());
        alerts.deleteSubscriptions(subscriptions.stream().map(Subscription::id).toList());
    }
}
