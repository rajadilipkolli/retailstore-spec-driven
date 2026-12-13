package com.example.retailstore.shared.ui;

import com.vaadin.flow.component.html.Anchor;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Links to the inventory areas shown alongside the main content. */
public class NavigationPanel extends VerticalLayout {

    /** Builds the inventory navigation links. */
    public NavigationPanel() {
        addClassName("navigation-panel");
        setWidth("min(100%, 14rem)");
        getStyle().set("flex", "0 0 auto");
        setSpacing(true);
        setPadding(true);
        add(new H3("Inventory"));
        addLink("Home", "/home");
        addLink("Product Catalog", "/products");
        addLink("Stock Tracking", "/stock");
        addLink("Suppliers", "/suppliers");
        addLink("Low-Stock Alerts", "/alerts");
        addLink("Inventory Dashboard", "/dashboard");
        if (isAdmin()) {
            addLink("Pending Accounts", "/admin/account-approvals");
        }
    }

    /** Adds a labeled link to an inventory route. */
    private void addLink(String label, String route) {
        add(new Anchor(route, label));
    }

    private boolean isAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.getAuthorities().stream()
                        .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }
}
