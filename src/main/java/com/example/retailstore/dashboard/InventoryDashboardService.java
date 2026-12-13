package com.example.retailstore.dashboard;

import com.example.retailstore.alerts.LowStockAlertReviewed;
import com.example.retailstore.alerts.LowStockAlertService;
import com.example.retailstore.catalog.Product;
import com.example.retailstore.catalog.ProductService;
import com.example.retailstore.stock.Stock;
import com.example.retailstore.stock.StockChangeType;
import com.example.retailstore.stock.StockHistory;
import com.example.retailstore.stock.StockHistoryRepository;
import com.example.retailstore.stock.StockLevelChanged;
import com.example.retailstore.stock.StockService;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.UIDetachedException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/** Provides current inventory metrics and refresh notifications for dashboard sessions. */
@Service
public class InventoryDashboardService {

    private final ProductService productService;
    private final StockService stockService;
    private final StockHistoryRepository historyRepository;
    private final LowStockAlertService alertService;
    private final TransactionTemplate snapshotTransaction;
    private final ConcurrentMap<UI, DashboardRefresher> dashboardRefreshers = new ConcurrentHashMap<>();
    private final Object refreshPipeline = new Object();
    private long snapshotSequence;

    /** Dependencies for current catalog, stock, history, and alert data. */
    public InventoryDashboardService(
            ProductService productService,
            StockService stockService,
            StockHistoryRepository historyRepository,
            LowStockAlertService alertService,
            PlatformTransactionManager transactionManager) {
        this.productService = productService;
        this.stockService = stockService;
        this.historyRepository = historyRepository;
        this.alertService = alertService;
        this.snapshotTransaction = new TransactionTemplate(transactionManager);
        // An AFTER_COMMIT listener can still have the completed write transaction bound to its thread.
        this.snapshotTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.snapshotTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshotTransaction.setReadOnly(true);
    }

    /** Calculates a current snapshot of inventory metrics and the dashboard's ranked lists. */
    public Snapshot snapshot() {
        return Objects.requireNonNull(snapshotTransaction.execute(status -> readSnapshot()));
    }

    private Snapshot readSnapshot() {
        List<Product> products = productService.listAll();
        List<Long> productIds = products.stream()
                .map(product -> Objects.requireNonNull(product.getId()))
                .toList();
        Map<Long, Stock> stocks = stockService.findByProductIds(productIds);
        Map<Long, Product> productsById = products.stream()
                .collect(Collectors.toMap(product -> Objects.requireNonNull(product.getId()), product -> product));

        List<InventoryItem> inventoryItems = products.stream()
                .map(product -> {
                    Long productId = Objects.requireNonNull(product.getId());
                    Stock stock = Objects.requireNonNull(stocks.get(productId));
                    BigDecimal totalValue =
                            product.getUnitCost().multiply(BigDecimal.valueOf(stock.getQuantityOnHand()));
                    return new InventoryItem(
                            productId,
                            product.getSku(),
                            product.getName(),
                            stock.getQuantityOnHand(),
                            product.getUnitCost(),
                            totalValue);
                })
                .toList();

        BigDecimal totalInventoryValue =
                inventoryItems.stream().map(InventoryItem::totalValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        long categoryCount =
                products.stream().map(Product::getCategory).distinct().count();
        long zeroStockCount = inventoryItems.stream()
                .filter(item -> item.quantityOnHand() == 0)
                .count();
        List<InventoryItem> mostValuableItems = inventoryItems.stream()
                .sorted(Comparator.comparing(InventoryItem::totalValue)
                        .reversed()
                        .thenComparing(InventoryItem::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(InventoryItem::sku))
                .limit(10)
                .toList();
        List<RecentStockChange> recentChanges = historyRepository.findTop10ByOrderByTimestampDescIdDesc().stream()
                .map(history -> toRecentStockChange(history, productsById))
                .toList();

        return new Snapshot(
                products.size(),
                categoryCount,
                totalInventoryValue,
                alertService.activeAlerts().size(),
                zeroStockCount,
                recentChanges,
                mostValuableItems);
    }

    /** Registers the current UI and queues its initial snapshot in the refresh pipeline. */
    public void registerDashboard(UI ui, Consumer<Snapshot> refresh) {
        synchronized (refreshPipeline) {
            DashboardRefresher dashboardRefresher = new DashboardRefresher(refresh);
            dashboardRefreshers.put(ui, dashboardRefresher);
            captureAndDeliverSnapshot(ui, dashboardRefresher);
        }
    }

    /** Removes a dashboard UI when its view is detached. */
    public void unregisterDashboard(UI ui) {
        synchronized (refreshPipeline) {
            dashboardRefreshers.remove(ui);
        }
    }

    /** Refreshes open dashboards only after the stock change and its alert reconciliation commit. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void stockLevelChanged(StockLevelChanged event) {
        refreshDashboards();
    }

    /** Refreshes open dashboards after an alert acknowledgement or reopening commits. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alertReviewed(LowStockAlertReviewed event) {
        refreshDashboards();
    }

    void refreshDashboards() {
        synchronized (refreshPipeline) {
            captureAndDeliverSnapshot();
        }
    }

    private void captureAndDeliverSnapshot(UI ui, DashboardRefresher refresh) {
        Snapshot snapshot = snapshot();
        long sequence = ++snapshotSequence;
        deliverSnapshot(ui, refresh, sequence, snapshot);
    }

    private void captureAndDeliverSnapshot() {
        if (dashboardRefreshers.isEmpty()) return;
        Snapshot snapshot = snapshot();
        long sequence = ++snapshotSequence;
        dashboardRefreshers.forEach((ui, refresh) -> deliverSnapshot(ui, refresh, sequence, snapshot));
    }

    private void deliverSnapshot(UI ui, DashboardRefresher refresh, long sequence, Snapshot snapshot) {
        if (snapshot.equals(refresh.queuedSnapshot)) return;
        try {
            ui.access(() -> {
                if (ui.isAttached() && dashboardRefreshers.get(ui) == refresh) {
                    refresh.deliver(sequence, snapshot);
                }
            });
            refresh.queuedSnapshot = snapshot;
        } catch (UIDetachedException ignored) {
            dashboardRefreshers.remove(ui, refresh);
        }
    }

    private static final class DashboardRefresher {
        private final Consumer<Snapshot> refresh;
        private long deliveredSequence;
        private @Nullable Snapshot queuedSnapshot;

        private DashboardRefresher(Consumer<Snapshot> refresh) {
            this.refresh = refresh;
        }

        private synchronized void deliver(long sequence, Snapshot snapshot) {
            if (sequence > deliveredSequence) {
                refresh.accept(snapshot);
                deliveredSequence = sequence;
            }
        }
    }

    private RecentStockChange toRecentStockChange(StockHistory history, Map<Long, Product> productsById) {
        Product product = Objects.requireNonNull(
                productsById.get(history.getProductId()), "Stock history references a missing product.");
        return new RecentStockChange(
                history.getProductId(),
                product.getSku(),
                product.getName(),
                history.getQuantity(),
                history.getChangeType(),
                history.getReason(),
                history.getTimestamp());
    }

    /** A point-in-time summary used by the dashboard view. */
    public record Snapshot(
            long productCount,
            long categoryCount,
            BigDecimal totalInventoryValue,
            long lowStockAlertCount,
            long zeroStockProductCount,
            List<RecentStockChange> recentChanges,
            List<InventoryItem> mostValuableItems) {}

    /** An inventory item ranked by the total value of its current stock. */
    public record InventoryItem(
            Long productId, String sku, String name, int quantityOnHand, BigDecimal unitCost, BigDecimal totalValue) {}

    /** A recent stock adjustment with its associated product details. */
    public record RecentStockChange(
            Long productId,
            String sku,
            String productName,
            int quantity,
            StockChangeType changeType,
            String reason,
            Instant timestamp) {}
}
