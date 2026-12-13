package com.example.retailstore.dashboard;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;
import org.postgresql.PGConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/** Refreshes this instance's dashboards when any instance commits inventory changes. */
@Component
class InventoryDashboardNotifications implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(InventoryDashboardNotifications.class);

    private final JdbcConnectionDetails connectionDetails;
    private final InventoryDashboardService dashboardService;
    private final long recoveryIntervalNanos;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile @Nullable Thread listenerThread;

    InventoryDashboardNotifications(
            JdbcConnectionDetails connectionDetails,
            InventoryDashboardService dashboardService,
            @Value("${app.dashboard.recovery-interval-ms:5000}") long recoveryIntervalMs) {
        if (recoveryIntervalMs <= 0) {
            throw new IllegalArgumentException("Dashboard recovery interval must be positive.");
        }
        this.connectionDetails = connectionDetails;
        this.dashboardService = dashboardService;
        this.recoveryIntervalNanos = Duration.ofMillis(recoveryIntervalMs).toNanos();
    }

    @Override
    public void start() {
        if (running.compareAndSet(false, true)) {
            listenerThread = Thread.ofVirtual()
                    .name("inventory-dashboard-notifications")
                    .uncaughtExceptionHandler(
                            (thread, failure) -> LOG.error("Dashboard notification listener failed.", failure))
                    .start(this::listen);
        }
    }

    private void listen() {
        try {
            while (running.get()) {
                try (Connection connection = openConnection();
                        var statement = connection.createStatement()) {
                    // LISTEN needs a session-affine connection, never a shared transactional pool connection.
                    connection.setAutoCommit(true);
                    statement.execute("LISTEN retailstore_inventory_changed");
                    PGConnection postgres = connection.unwrap(PGConnection.class);
                    refreshDashboards();
                    long lastRefresh = System.nanoTime();
                    while (running.get()) {
                        var notifications = postgres.getNotifications(1000);
                        long now = System.nanoTime();
                        if ((notifications != null && notifications.length > 0)
                                || now - lastRefresh >= recoveryIntervalNanos) {
                            refreshDashboards();
                            lastRefresh = now;
                        }
                    }
                } catch (SQLException failure) {
                    if (running.get()) {
                        LOG.warn(
                                "Dashboard notification connection lost; reconnecting and reloading current state.",
                                failure);
                    }
                }
                if (running.get()) {
                    try {
                        TimeUnit.SECONDS.sleep(1);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        } finally {
            running.set(false);
        }
    }

    private Connection openConnection() throws SQLException {
        Properties properties = new Properties();
        String username = connectionDetails.getUsername();
        String password = connectionDetails.getPassword();
        if (username != null) {
            properties.setProperty("user", username);
        }
        if (password != null) {
            properties.setProperty("password", password);
        }
        properties.setProperty("ApplicationName", "retailstore-dashboard-listener");
        properties.setProperty("connectTimeout", "5");
        properties.setProperty("socketTimeout", "10");
        properties.setProperty("tcpKeepAlive", "true");
        return DriverManager.getConnection(connectionDetails.getJdbcUrl(), properties);
    }

    private void refreshDashboards() {
        try {
            dashboardService.refreshDashboards();
        } catch (DataAccessException | CannotCreateTransactionException failure) {
            LOG.warn("Dashboard snapshot reload failed; retrying on the next notification or recovery poll.", failure);
        }
    }

    @Override
    public void stop() {
        running.set(false);
        Thread thread = listenerThread;
        if (thread != null) {
            thread.interrupt();
            try {
                if (!thread.join(Duration.ofSeconds(10))) {
                    LOG.error("Dashboard notification listener did not stop within ten seconds.");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted while stopping the dashboard notification listener.", interrupted);
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
