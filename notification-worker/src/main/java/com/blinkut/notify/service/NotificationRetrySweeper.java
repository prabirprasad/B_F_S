package com.blinkut.notify.service;

import com.blinkut.notify.domain.NotificationRecord;
import com.blinkut.notify.jdbc.NotifyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class NotificationRetrySweeper {

    private static final Logger log = LoggerFactory.getLogger(NotificationRetrySweeper.class);

    private final NotifyRepository repository;
    private final NotificationProcessor processor;

    public NotificationRetrySweeper(NotifyRepository repository, NotificationProcessor processor) {
        this.repository = repository;
        this.processor = processor;
    }

    @Scheduled(fixedDelayString = "${blinkut.notify.retry-sweep-ms:2000}")
    public void retryFailed() {
        for (NotificationRecord notification : repository.findRetryable(50)) {
            try {
                processor.retry(notification);
            } catch (RuntimeException ex) {
                log.warn("Retry still failing for notification {}", notification.id(), ex);
            }
        }
    }
}
