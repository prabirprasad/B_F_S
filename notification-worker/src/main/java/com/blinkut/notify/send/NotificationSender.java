package com.blinkut.notify.send;

import com.blinkut.notify.domain.NotificationRecord;

public interface NotificationSender {

    void send(NotificationRecord notification);
}
