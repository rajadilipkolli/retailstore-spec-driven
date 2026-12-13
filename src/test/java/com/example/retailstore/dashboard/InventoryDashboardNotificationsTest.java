package com.example.retailstore.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.transaction.CannotCreateTransactionException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class InventoryDashboardNotificationsTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:19-alpine");

    @BeforeAll
    static void migrate() throws Exception {
        var database =
                DatabaseFactory.getInstance().findCorrectDatabaseImplementation(new JdbcConnection(connection()));
        try (var resources = new ClassLoaderResourceAccessor();
                var liquibase = new Liquibase("db/changelog/db.changelog-master.xml", resources, database)) {
            liquibase.update(new Contexts(), new LabelExpression());
        }
    }

    @Test
    void broadcastsCommittedChangesToIndependentInstancesButNotRolledBackChanges() throws Exception {
        try (var first = new Instance(60_000);
                var second = new Instance(60_000);
                Connection writer = connection();
                var statement = writer.createStatement()) {
            first.awaitRefresh();
            second.awaitRefresh();
            writer.setAutoCommit(false);
            statement.executeUpdate("UPDATE products SET name = name");
            assertThat(first.refreshes.poll(200, TimeUnit.MILLISECONDS)).isNull();
            assertThat(second.refreshes.poll(200, TimeUnit.MILLISECONDS)).isNull();

            writer.commit();

            first.awaitRefresh();
            second.awaitRefresh();

            statement.executeUpdate("UPDATE stocks SET quantity_on_hand = quantity_on_hand");
            writer.rollback();
            assertThat(first.refreshes.poll(200, TimeUnit.MILLISECONDS)).isNull();
            assertThat(second.refreshes.poll(200, TimeUnit.MILLISECONDS)).isNull();
        }
    }

    @Test
    void reconnectsAndReloadsAfterListenerConnectionIsTerminated() throws Exception {
        try (var instance = new Instance(60_000);
                Connection writer = connection();
                var statement = writer.createStatement()) {
            instance.awaitRefresh();
            try (var rows = statement.executeQuery("""
                    SELECT pg_terminate_backend(pid)
                    FROM pg_stat_activity
                    WHERE application_name = 'retailstore-dashboard-listener' AND datname = current_database()
                    """)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBoolean(1)).isTrue();
            }
            statement.executeUpdate("UPDATE low_stock_alerts SET acknowledged = acknowledged");

            instance.awaitRefresh();
            assertThat(instance.listener.isRunning()).isTrue();
        }
    }

    @Test
    void recoveryPollingRefreshesWithoutAnyNotification() throws Exception {
        try (var instance = new Instance(1000)) {
            instance.awaitRefresh();

            instance.awaitRefresh();
        }
    }

    @Test
    void recoveryPollingRetriesAfterTransactionStartupFailure() throws InterruptedException {
        var recovered = new CountDownLatch(1);
        var service = mock(InventoryDashboardService.class);
        doThrow(new CannotCreateTransactionException("Database connection unavailable"))
                .doAnswer(invocation -> {
                    recovered.countDown();
                    return null;
                })
                .when(service)
                .refreshDashboards();
        var listener = new InventoryDashboardNotifications(connectionDetails(), service, 1000);
        listener.start();
        try {
            assertThat(recovered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(listener.isRunning()).isTrue();
        } finally {
            listener.stop();
        }
    }

    private static Connection connection() throws Exception {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    }

    private static JdbcConnectionDetails connectionDetails() {
        return new JdbcConnectionDetails() {
            @Override
            public String getJdbcUrl() {
                return POSTGRES.getJdbcUrl();
            }

            @Override
            public String getUsername() {
                return POSTGRES.getUsername();
            }

            @Override
            public String getPassword() {
                return POSTGRES.getPassword();
            }
        };
    }

    private static final class Instance implements AutoCloseable {
        private final BlockingQueue<Boolean> refreshes = new LinkedBlockingQueue<>();
        private final InventoryDashboardNotifications listener;

        private Instance(long recoveryIntervalMs) {
            InventoryDashboardService service = mock(InventoryDashboardService.class);
            doAnswer(invocation -> {
                        refreshes.add(true);
                        return null;
                    })
                    .when(service)
                    .refreshDashboards();
            listener = new InventoryDashboardNotifications(connectionDetails(), service, recoveryIntervalMs);
            listener.start();
        }

        private void awaitRefresh() throws InterruptedException {
            assertThat(refreshes.poll(10, TimeUnit.SECONDS)).isTrue();
        }

        @Override
        public void close() {
            listener.stop();
            assertThat(listener.isRunning()).isFalse();
        }
    }
}
