# UC-005: Inventory Dashboard

> Users access a dashboard providing a high-level overview of inventory status, key metrics, and alerts.

---

**As a** Inventory Manager, **I want to** see a dashboard with key inventory metrics and status at a glance **so that** I can quickly assess the health of inventory and identify issues.

**Status:** Pending
**Date:** 2024-01-01

---

## Main Flow

- I log in or open the application
- The dashboard page is displayed as the home/default view
- I see the following sections:
  - Total product count and categories
  - Total stock value (quantity × unit cost sum)
  - Number of low-stock alerts
  - Number of products with zero stock
  - Recent stock transactions (last 10 changes)
  - Top 10 most valuable inventory items (by total value)
- I can click on any metric to drill down to detailed information
- I can click on an alert summary to jump to the alerts page
- Dashboard updates in real-time as stock levels or alert review states change

---

## Business Rules

| ID | Rule |
|----|------|
| BR-01 | Stock value is calculated as quantityOnHand × unitCost |
| BR-02 | Low-stock count includes only unacknowledged alerts |
| BR-03 | Zero-stock products are highlighted separately |
| BR-04 | Dashboard metrics are recalculated after stock or alert-review state changes commit |
| BR-05 | Only current data is shown; historical comparisons are not included |

### Multi-instance refresh

All instances share PostgreSQL. Statement triggers on products, stocks, stock history, and low-stock alerts issue
`NOTIFY retailstore_inventory_changed`; PostgreSQL delivers notifications only after the transaction commits.
Each instance maintains its own `LISTEN` connection and refreshes only its attached Vaadin UIs. The service's local
locks order snapshots within that instance; they are deliberately not distributed locks.

The listener reloads current state after reconnecting and every five seconds (`app.dashboard.recovery-interval-ms`)
to recover missed notifications. Notifications are invalidation hints, not durable business events. Repeated identical
snapshots do not redraw the UI, and a batch of notifications produces one shared snapshot for local dashboards.

Deployment requires a session-affine PostgreSQL connection for `LISTEN` (direct PostgreSQL or session-mode pooling,
not PgBouncer transaction pooling). Allow one additional database connection per application instance outside Hikari,
and include it when sizing PostgreSQL's connection limit. Use the same database and schema on every instance.
Vaadin sessions still require load-balancer affinity; this refresh mechanism does not replicate HTTP sessions.

---

## Acceptance Criteria

- [ ] Dashboard displays total product count
- [ ] Dashboard shows total inventory value (sum of all stock × cost)
- [ ] Dashboard shows count of low-stock alerts
- [ ] Dashboard shows count of zero-stock products
- [ ] Recent stock transactions are displayed with timestamp and reason
- [ ] Top inventory value items are ranked and displayed
- [ ] All metrics update when stock is adjusted
- [ ] Acknowledging or reopening an alert refreshes the displayed alert count after the change commits
- [ ] Clicking metrics navigates to appropriate detail pages
- [ ] Dashboard is responsive and loads quickly

---

## Tests

- [ ] `InventoryDashboardTest` — Verify dashboard displays and calculates metrics correctly
- [ ] `DashboardMetricsTest` — Test metric calculations for stock value and counts
- [ ] `DashboardNavigationTest` — Verify drill-down links work correctly
- [ ] `DashboardUpdateTest` — Verify real-time updates when stock changes

## Visual Verification

- [x] Root and dashboard routes verified at 1920×1080.
- [x] Metrics, transactions, ranked inventory, drill-down navigation, and alert refresh verified.
- [x] Shared navigation is constrained to a readable sidebar; no page-level overflow at desktop, tablet, or mobile.

---

## Navigation

Authenticated users reach the Inventory Dashboard through the shared navigation panel on `/home`. The panel links to Home, Product Catalog, Stock Tracking, Suppliers, Low-Stock Alerts, and Inventory Dashboard. Dashboard routes require authentication and reject anonymous Flow navigation.

Any administrative configuration controls are restricted to users with the `ADMIN` role.

## UI / Routes

The dashboard is the main landing page and overview.

| Route | Access | Notes |
|-------|--------|-------|
| `/` | authenticated | Main dashboard with inventory metrics and alerts |
| `/dashboard` | authenticated | Same as root (alternative route) |
