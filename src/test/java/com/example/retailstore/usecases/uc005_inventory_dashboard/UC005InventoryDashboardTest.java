package com.example.retailstore.usecases.uc005_inventory_dashboard;

import static org.assertj.core.api.Assertions.assertThat;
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
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.server.Command;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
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
    @WithAnonymousUser
    void mainFlow_dashboardIsAvailableAtRootAndAliasRoutes() {
        navigate(InventoryDashboardView.class);
        assertThat(find(H1.class).single().getText()).isEqualTo("Inventory Dashboard");

        UI.getCurrent().navigate("dashboard");

        assertThat(find(H1.class).single().getText()).isEqualTo("Inventory Dashboard");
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
    void br04_stockChangesNotifyDashboardsWithOneSharedSnapshot() {
        Product product = createProduct("SKU-508", "Hand Saw", "Tools", "6.00", 8, 2);
        UI firstUi = mock(UI.class);
        UI secondUi = mock(UI.class);
        AtomicInteger refreshCount = new AtomicInteger();
        AtomicReference<InventoryDashboardService.Snapshot> firstSnapshot = new AtomicReference<>();
        AtomicReference<InventoryDashboardService.Snapshot> secondSnapshot = new AtomicReference<>();
        when(firstUi.isAttached()).thenReturn(true);
        when(secondUi.isAttached()).thenReturn(true);
        doAnswer(invocation -> {
                    invocation.<Command>getArgument(0).execute();
                    return null;
                })
                .when(firstUi)
                .access(any(Command.class));
        doAnswer(invocation -> {
                    invocation.<Command>getArgument(0).execute();
                    return null;
                })
                .when(secondUi)
                .access(any(Command.class));
        dashboardService.registerDashboard(firstUi, snapshot -> {
            refreshCount.incrementAndGet();
            firstSnapshot.set(snapshot);
        });
        dashboardService.registerDashboard(secondUi, secondSnapshot::set);

        try {
            stockService.adjust(Objects.requireNonNull(product.getId()), StockChangeType.OUT, 3, "Job usage");

            assertThat(refreshCount).hasValue(1);
            assertThat(firstSnapshot.get()).isSameAs(secondSnapshot.get());
            assertThat(dashboardService.snapshot().totalInventoryValue()).isEqualByComparingTo("30.00");
        } finally {
            dashboardService.unregisterDashboard(firstUi);
            dashboardService.unregisterDashboard(secondUi);
        }
        assertThat(dashboardService.snapshot().recentChanges()).hasSize(1);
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
