package com.blinkut.platform.observability;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;

import javax.sql.DataSource;

public final class PoolPressure {

    private PoolPressure() {
    }

    public static int waitingThreads(DataSource dataSource) {
        if (!(dataSource instanceof HikariDataSource hikari)) {
            return 0;
        }
        HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
        return pool == null ? 0 : pool.getThreadsAwaitingConnection();
    }
}
