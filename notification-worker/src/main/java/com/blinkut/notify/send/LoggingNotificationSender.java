package com.blinkut.notify.send;

import com.blinkut.notify.config.NotifyProperties;
import com.blinkut.notify.domain.NotificationRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoggingNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationSender.class);

    private final NotifyProperties properties;

    public LoggingNotificationSender(NotifyProperties properties) {
        this.properties = properties;
    }

    @Override
    public void send(NotificationRecord notification) {
        if (properties.failSend()) {
            throw new IllegalStateException("Notification send stub failed");
        }
        log.info(
                "notification sent channel={} template={} userId={} orderId={} reservationId={} eventId={}",
                notification.channel(),
                notification.template(),
                notification.userId(),
                notification.orderId(),
                notification.reservationId(),
                notification.eventId()
        );
    }
}
