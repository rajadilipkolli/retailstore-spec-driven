package com.example.retailstore.usecases.uc005_inventory_dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.retailstore.alerts.LowStockAlertService;
import com.example.retailstore.catalog.Product;
import com.example.retailstore.catalog.ProductService;
import com.example.retailstore.dashboard.InventoryDashboardService;
import com.example.retailstore.dashboard.InventoryDashboardService.InventoryItem;
import com.example.retailstore.dashboard.InventoryDashboardService.RecentStockChange;
import com.example.retailstore.dashboard.InventoryDashboardView;
import com.example.retailstore.stock.StockChangeType;
import com.example.retailstore.stock.StockService;
import com.example.retailstore.usecases.TestcontainersConfig;
import com.vaadin.browserless.SpringBrowserlessTest;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.UIDetachedException;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.server.Command;
import java.math.BigDecimal;
import java.sql.Connection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
class UC005InventoryDashboardTest extends SpringBrowserlessTest {

    @Autowired
    private ProductService productService;

    @Autowired
    private StockService stockService;

    @Autowired
    private LowStockAlertService alertService;

    @Autowired
    private InventoryDashboardService dashboardService;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void clearData() {
        alertService.deleteAll();
        productService.deleteAll();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void mainFlow_displaysMetricsTransactionsAndRankedInventory() {
        Product freeStock = createProduct("SKU-501", "Bench Vise", "Tools", "2.50", 8, 2);
        Product valuableStock = createProduct("SKU-502", "Safety Helmet", "Safety", "4.00", 5, 1);
        stockService.adjust(Objects.requireNonNull(freeStock.getId()), StockChangeType.OUT, 8, "Cycle count");
        stockService.adjust(Objects.requireNonNull(valuableStock.getId()), StockChangeType.OUT, 4, "Customer order");

        navigate(InventoryDashboardView.class);

        InventoryDashboardService.Snapshot snapshot = dashboardService.snapshot();
        assertThat(snapshot.productCount()).isEqualTo(2);
        assertThat(snapshot.categoryCount()).isEqualTo(2);
        assertThat(snapshot.totalInventoryValue()).isEqualByComparingTo("4.00");
        assertThat(snapshot.lowStockAlertCount()).isEqualTo(2);
        assertThat(snapshot.zeroStockProductCount()).isEqualTo(1);
        assertThat(snapshot.recentChanges())
                .extracting(RecentStockChange::reason)
                .contains("Cycle count", "Customer order");
        assertThat(snapshot.mostValuableItems()).extracting(InventoryItem::sku).containsExactly("SKU-502", "SKU-501");

        InventoryDashboardView view = find(InventoryDashboardView.class).single();
        assertThat(find(H1.class).single().getText()).isEqualTo("Inventory Dashboard");
        assertThat(descendants(view).filter(Grid.class::isInstance).count()).isEqualTo(2);
        assertThat(descendants(view)
                        .filter(Anchor.class::isInstance)
                        .map(Anchor.class::cast)
                        .map(Anchor::getHref))
                .contains("/alerts", "/stock", "/products");
    }

    @Test
    @WithMockUser(roles = "WAREHOUSE_STAFF")
    void mainFlow_dashboardIsAvailableAtRootAndAliasRoutes() {
        navigate(InventoryDashboardView.class);
        assertThat(find(H1.class).single().getText()).isEqualTo("Inventory Dashboard");

        UI.getCurrent().navigate("dashboard");

        assertThat(find(H1.class).single().getText()).isEqualTo("Inventory Dashboard");
    }

    @Test
    @WithAnonymousUser
    void mainFlow_anonymousFlowNavigationToDashboardIsDenied() {
        assertThatThrownBy(() -> navigate(InventoryDashboardView.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LoginView")
                .hasMessageContaining("InventoryDashboardView");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br01_inventoryValueUsesCurrentQuantityAndUnitCost() {
        Product product = createProduct("SKU-503", "Torque Wrench", "Tools", "3.25", 10, 2);

        stockService.adjust(Objects.requireNonNull(product.getId()), StockChangeType.OUT, 4, "Usage");

        assertThat(dashboardService.snapshot().totalInventoryValue()).isEqualByComparingTo("19.50");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br02_lowStockCountExcludesAcknowledgedAlerts() {
        Product acknowledged = createProduct("SKU-504", "Clamp", "Tools", "2.00", 5, 1);
        Product unacknowledged = createProduct("SKU-505", "Drill", "Tools", "3.00", 5, 1);
        stockService.adjust(Objects.requireNonNull(acknowledged.getId()), StockChangeType.OUT, 4, "Order A");
        stockService.adjust(Objects.requireNonNull(unacknowledged.getId()), StockChangeType.OUT, 4, "Order B");
        Long alertId = Objects.requireNonNull(alertService.activeAlerts().stream()
                .filter(alert -> alert.getProductId().equals(acknowledged.getId()))
                .findFirst()
                .orElseThrow()
                .getId());

        alertService.acknowledge(alertId);

        assertThat(dashboardService.snapshot().lowStockAlertCount()).isEqualTo(1);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br03_zeroStockProductsHaveAnIndependentCount() {
        Product zeroStock = createProduct("SKU-506", "Socket Set", "Tools", "5.00", 4, 1);
        createProduct("SKU-507", "Work Gloves", "Safety", "2.00", 4, 1);
        stockService.adjust(Objects.requireNonNull(zeroStock.getId()), StockChangeType.OUT, 4, "Count correction");

        assertThat(dashboardService.snapshot().zeroStockProductCount()).isEqualTo(1);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br04_registeringDashboardOnlySendsInitialSnapshotToThatDashboard() {
        UI first = mock(UI.class);
        UI second = mock(UI.class);
        when(first.isAttached()).thenReturn(true);
        when(second.isAttached()).thenReturn(true);
        doAnswer(invocation -> {
                    invocation.<Command>getArgument(0).execute();
                    return null;
                })
                .when(first)
                .access(any(Command.class));
        doAnswer(invocation -> {
                    invocation.<Command>getArgument(0).execute();
                    return null;
                })
                .when(second)
                .access(any(Command.class));
        List<InventoryDashboardService.Snapshot> firstSnapshots = new CopyOnWriteArrayList<>();
        List<InventoryDashboardService.Snapshot> secondSnapshots = new CopyOnWriteArrayList<>();

        dashboardService.registerDashboard(first, firstSnapshots::add);
        try {
            dashboardService.registerDashboard(second, secondSnapshots::add);

            assertThat(firstSnapshots).hasSize(1);
            assertThat(secondSnapshots).hasSize(1);
        } finally {
            dashboardService.unregisterDashboard(first);
            dashboardService.unregisterDashboard(second);
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br04_committedDatabaseChangesRefreshWithoutALocalSpringEvent() throws Exception {
        Product product = createProduct("SKU-508C", "Cross-instance saw", "Tools", "2.00", 10, 1);
        UI ui = mock(UI.class);
        when(ui.isAttached()).thenReturn(true);
        doAnswer(invocation -> {
                    invocation.<Command>getArgument(0).execute();
                    return null;
                })
                .when(ui)
                .access(any(Command.class));
        var snapshots = new LinkedBlockingQueue<InventoryDashboardService.Snapshot>();
        dashboardService.registerDashboard(ui, snapshots::add);
        assertThat(Objects.requireNonNull(snapshots.poll(5, TimeUnit.SECONDS)).totalInventoryValue())
                .isEqualByComparingTo("20.00");

        try (Connection writer = dataSource.getConnection();
                var statement = writer.prepareStatement("UPDATE products SET unit_cost = ? WHERE id = ?")) {
            writer.setAutoCommit(false);
            statement.setBigDecimal(1, new BigDecimal("3.00"));
            statement.setLong(2, Objects.requireNonNull(product.getId()));
            assertThat(statement.executeUpdate()).isEqualTo(1);
            assertThat(snapshots.poll(200, TimeUnit.MILLISECONDS)).isNull();

            writer.commit();

            assertThat(Objects.requireNonNull(snapshots.poll(10, TimeUnit.SECONDS))
                            .totalInventoryValue())
                    .isEqualByComparingTo("30.00");

            statement.setBigDecimal(1, new BigDecimal("7.00"));
            assertThat(statement.executeUpdate()).isEqualTo(1);
            writer.rollback();
            assertThat(snapshots.poll(200, TimeUnit.MILLISECONDS)).isNull();
        } finally {
            dashboardService.unregisterDashboard(ui);
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br04_stockChangesNotifyDashboardsWithOneSharedSnapshot() throws InterruptedException {
        Product product = createProduct("SKU-508", "Hand Saw", "Tools", "6.00", 8, 2);
        List<UI> dashboards = List.of(mock(UI.class), mock(UI.class), mock(UI.class));
        var snapshots = new LinkedBlockingQueue<InventoryDashboardService.Snapshot>();
        AtomicBoolean firstAccess = new AtomicBoolean(true);
        for (UI ui : dashboards) {
            when(ui.isAttached()).thenReturn(true);
            doAnswer(invocation -> {
                        if (firstAccess.getAndSet(false)) {
                            throw new UIDetachedException();
                        }
                        invocation.<Command>getArgument(0).execute();
                        return null;
                    })
                    .when(ui)
                    .access(any(Command.class));
            dashboardService.registerDashboard(ui, snapshots::add);
        }
        snapshots.clear();

        try {
            stockService.adjust(Objects.requireNonNull(product.getId()), StockChangeType.OUT, 3, "Job usage");

            InventoryDashboardService.Snapshot first = Objects.requireNonNull(snapshots.poll(10, TimeUnit.SECONDS));
            InventoryDashboardService.Snapshot second = Objects.requireNonNull(snapshots.poll(10, TimeUnit.SECONDS));
            assertThat(first).isSameAs(second);
            assertThat(first.totalInventoryValue()).isEqualByComparingTo("30.00");
        } finally {
            dashboards.forEach(dashboardService::unregisterDashboard);
        }
        assertThat(dashboardService.snapshot().recentChanges()).hasSize(1);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br04_doesNotApplyAnOlderSnapshotAfterANewerOne() throws InterruptedException {
        Product product = createProduct("SKU-508A", "Back Saw", "Tools", "6.00", 8, 2);
        UI ui = mock(UI.class);
        when(ui.isAttached()).thenReturn(true);
        var deliveries = new LinkedBlockingQueue<Command>();
        List<InventoryDashboardService.Snapshot> applied = new CopyOnWriteArrayList<>();
        doAnswer(invocation -> {
                    deliveries.add(invocation.getArgument(0));
                    return null;
                })
                .when(ui)
                .access(any(Command.class));
        dashboardService.registerDashboard(ui, applied::add);

        try {
            Command initial = Objects.requireNonNull(deliveries.poll(5, TimeUnit.SECONDS));

            stockService.adjust(Objects.requireNonNull(product.getId()), StockChangeType.OUT, 3, "Job usage");

            Command updated = Objects.requireNonNull(deliveries.poll(10, TimeUnit.SECONDS));
            updated.execute();
            initial.execute();

            assertThat(applied)
                    .singleElement()
                    .extracting(InventoryDashboardService.Snapshot::totalInventoryValue)
                    .isEqualTo(new BigDecimal("30.00"));
        } finally {
            dashboardService.unregisterDashboard(ui);
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br04_acknowledgingAndReopeningRefreshTheAlertCountAfterCommit() throws InterruptedException {
        Product product = createProduct("SKU-508B", "Hacksaw", "Tools", "6.00", 2, 2);
        Long alertId =
                Objects.requireNonNull(alertService.activeAlerts().getFirst().getId());
        UI ui = mock(UI.class);
        when(ui.isAttached()).thenReturn(true);
        doAnswer(invocation -> {
                    invocation.<Command>getArgument(0).execute();
                    return null;
                })
                .when(ui)
                .access(any(Command.class));
        var snapshots = new LinkedBlockingQueue<InventoryDashboardService.Snapshot>();
        dashboardService.registerDashboard(ui, snapshots::add);
        snapshots.clear();

        try {
            alertService.acknowledge(alertId);
            InventoryDashboardService.Snapshot acknowledged =
                    Objects.requireNonNull(snapshots.poll(10, TimeUnit.SECONDS));
            alertService.acknowledge(alertId);
            alertService.reopen(alertId);
            InventoryDashboardService.Snapshot reopened = Objects.requireNonNull(snapshots.poll(10, TimeUnit.SECONDS));

            assertThat(List.of(acknowledged, reopened))
                    .extracting(InventoryDashboardService.Snapshot::lowStockAlertCount)
                    .containsExactly(0L, 1L);
        } finally {
            dashboardService.unregisterDashboard(ui);
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br05_listsOnlyTenRecentChangesAndTenMostValuableItems() {
        for (int index = 1; index <= 11; index++) {
            Product product = createProduct(
                    "SKU-5" + String.format("%02d", index),
                    "Item " + index,
                    "Category " + (index % 2),
                    Integer.toString(index),
                    20,
                    1);
            stockService.adjust(Objects.requireNonNull(product.getId()), StockChangeType.OUT, 1, "Adjustment " + index);
        }

        InventoryDashboardService.Snapshot snapshot = dashboardService.snapshot();

        assertThat(snapshot.recentChanges()).hasSize(10);
        assertThat(snapshot.mostValuableItems()).hasSize(10);
        assertThat(snapshot.mostValuableItems().getFirst().sku()).isEqualTo("SKU-511");
        assertThat(snapshot.mostValuableItems()).extracting(InventoryItem::sku).doesNotContain("SKU-501");
    }

    private Product createProduct(
            String sku, String name, String category, String unitCost, int initialStock, int reorderLevel) {
        return productService.save(sku, name, category, "", new BigDecimal(unitCost), reorderLevel, initialStock);
    }

    private Stream<Component> descendants(Component component) {
        return Stream.concat(Stream.of(component), component.getChildren().flatMap(this::descendants));
    }
}
