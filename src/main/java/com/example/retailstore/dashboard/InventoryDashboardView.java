package com.example.retailstore.dashboard;

import com.example.retailstore.dashboard.InventoryDashboardService.InventoryItem;
import com.example.retailstore.dashboard.InventoryDashboardService.RecentStockChange;
import com.example.retailstore.dashboard.InventoryDashboardService.Snapshot;
import com.example.retailstore.shared.ui.NavigationPanel;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.component.html.H2;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.router.RouteAlias;
import com.vaadin.flow.server.auth.AnonymousAllowed;
import java.util.Objects;

/** Public inventory overview with current metrics, alerts, and recent activity. */
@Route("")
@RouteAlias("dashboard")
@AnonymousAllowed
public class InventoryDashboardView extends VerticalLayout {

    private final InventoryDashboardService dashboardService;
    private final Div metrics = new Div();
    private final Grid<RecentStockChange> recentChangesGrid = new Grid<>(RecentStockChange.class, false);
    private final Grid<InventoryItem> mostValuableGrid = new Grid<>(InventoryItem.class, false);

    /** Loads current dashboard data and subscribes the view to committed stock changes. */
    public InventoryDashboardView(InventoryDashboardService dashboardService) {
        this.dashboardService = dashboardService;
        addClassName("inventory-dashboard");
        setSpacing(true);
        setPadding(true);
        configureGrids();

        VerticalLayout content = new VerticalLayout(
                new H1("Inventory Dashboard"),
                metrics,
                new Div(
                        section("Recent stock transactions", recentChangesGrid),
                        section("Top inventory value items", mostValuableGrid)));
        content.addClassName("inventory-dashboard-content");
        content.setWidthFull();

        HorizontalLayout layout = new HorizontalLayout(new NavigationPanel(), content);
        layout.addClassName("dashboard-layout");
        layout.setWidthFull();
        layout.setFlexGrow(1, content);
        add(layout);
        refresh();

        addAttachListener(event -> dashboardService.registerDashboard(event.getUI(), this::refresh));
        addDetachListener(event -> dashboardService.unregisterDashboard(event.getUI()));
    }

    private VerticalLayout section(String title, Grid<?> grid) {
        VerticalLayout section = new VerticalLayout(new H2(title), grid);
        section.addClassName("dashboard-section");
        section.setWidthFull();
        return section;
    }

    private void configureGrids() {
        recentChangesGrid
                .addColumn(RecentStockChange::timestamp)
                .setHeader("Timestamp")
                .setSortable(true);
        recentChangesGrid
                .addColumn(RecentStockChange::productName)
                .setHeader("Product")
                .setSortable(true);
        recentChangesGrid.addColumn(RecentStockChange::sku).setHeader("SKU").setSortable(true);
        recentChangesGrid
                .addColumn(RecentStockChange::changeType)
                .setHeader("Type")
                .setSortable(true);
        recentChangesGrid
                .addColumn(RecentStockChange::quantity)
                .setHeader("Quantity")
                .setSortable(true);
        recentChangesGrid.addColumn(RecentStockChange::reason).setHeader("Reason");
        recentChangesGrid.asSingleSelect().addValueChangeListener(event -> {
            if (event.getValue() != null) {
                navigateToStock(event.getValue().productId());
            }
        });

        mostValuableGrid.addColumn(InventoryItem::name).setHeader("Product").setSortable(true);
        mostValuableGrid.addColumn(InventoryItem::sku).setHeader("SKU").setSortable(true);
        mostValuableGrid
                .addColumn(InventoryItem::quantityOnHand)
                .setHeader("Quantity")
                .setSortable(true);
        mostValuableGrid.addColumn(item -> item.unitCost().toPlainString()).setHeader("Unit cost");
        mostValuableGrid
                .addColumn(item -> item.totalValue().toPlainString())
                .setHeader("Total value")
                .setSortable(true);
        mostValuableGrid.asSingleSelect().addValueChangeListener(event -> {
            if (event.getValue() != null) {
                navigateToStock(event.getValue().productId());
            }
        });
    }

    private void refresh() {
        Snapshot snapshot = dashboardService.snapshot();
        metrics.removeAll();
        metrics.add(
                metric("Total products", snapshot.productCount(), "/products"),
                metric("Categories", snapshot.categoryCount(), "/products"),
                metric("Total inventory value", snapshot.totalInventoryValue().toPlainString(), "/stock"),
                metric("Low-stock alerts", snapshot.lowStockAlertCount(), "/alerts"),
                metric("Zero-stock products", snapshot.zeroStockProductCount(), "/stock"));
        recentChangesGrid.setItems(snapshot.recentChanges());
        mostValuableGrid.setItems(snapshot.mostValuableItems());
    }

    private Anchor metric(String label, Object value, String href) {
        Anchor metric = new Anchor(href);
        metric.addClassName("dashboard-metric");
        Span metricValue = new Span(value.toString());
        metricValue.addClassName("dashboard-metric-value");
        metric.add(new Span(label), metricValue);
        return metric;
    }

    private void navigateToStock(Long productId) {
        UI.getCurrent().navigate("stock/" + Objects.requireNonNull(productId));
    }
}
