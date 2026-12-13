package com.example.retailstore.performance;

import com.example.retailstore.alerts.LowStockAlert;
import com.example.retailstore.alerts.LowStockAlertService;
import com.example.retailstore.catalog.Product;
import com.example.retailstore.catalog.ProductService;
import com.example.retailstore.security.AccountApprovalService;
import com.example.retailstore.security.AccountApprovalService.AccountDecision;
import com.example.retailstore.security.AccountApprovalService.DecisionAction;
import com.example.retailstore.security.AccountService;
import com.example.retailstore.stock.StockChangeType;
import com.example.retailstore.stock.StockService;
import com.example.retailstore.suppliers.Supplier;
import com.example.retailstore.suppliers.SupplierService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Test-classpath protocol adapter; it does not exist in the production application. */
@RestController
@Profile("performance")
@RequestMapping("/performance/actions")
class PerformanceActionController {

    private final AtomicLong sequence = new AtomicLong();
    private final Map<Long, Object> alertLocks = new ConcurrentHashMap<>();
    private final String runnerToken;
    private final AccountService accountService;
    private final PerformanceMailAudit mailAudit;
    private final AccountApprovalService approvalService;
    private final ProductService productService;
    private final StockService stockService;
    private final SupplierService supplierService;
    private final LowStockAlertService alertService;

    PerformanceActionController(
            @Value("${performance.runner-token}") String runnerToken,
            AccountService accountService,
            PerformanceMailAudit mailAudit,
            AccountApprovalService approvalService,
            ProductService productService,
            StockService stockService,
            SupplierService supplierService,
            LowStockAlertService alertService) {
        this.runnerToken = runnerToken;
        this.accountService = accountService;
        this.mailAudit = mailAudit;
        this.approvalService = approvalService;
        this.productService = productService;
        this.stockService = stockService;
        this.supplierService = supplierService;
        this.alertService = alertService;
    }

    @PostMapping("/register")
    Map<String, Object> register(@RequestHeader("X-Performance-Token") String token) {
        authorizeRunner(token);
        String email = "perf-load-%d@example.test".formatted(sequence.incrementAndGet());
        boolean created = accountService.register(email, "Performance123!", Set.of("WAREHOUSE_STAFF"));
        return Map.of("email", email, "created", created);
    }

    @PostMapping("/forgot-password")
    Map<String, Object> forgotPassword(@RequestHeader("X-Performance-Token") String token) {
        authorizeRunner(token);
        return mailAudit.auditPasswordReset(() -> accountService.requestPasswordReset("perf-user@example.test"));
    }

    @PostMapping("/catalog")
    Map<String, Object> catalog(@RequestHeader("X-Performance-Token") String token) {
        authorizeRunner(token);
        List<Product> products = productService.listAll();
        return Map.of("count", products.size(), "firstSku", products.getFirst().getSku());
    }

    @PostMapping("/adjust-stock")
    Map<String, Object> adjustStock(@RequestHeader("X-Performance-Token") String token) {
        authorizeRunner(token);
        List<Product> products = productService.listAll().stream()
                .filter(product -> stockService
                                .findByProductId(Objects.requireNonNull(product.getId()))
                                .getQuantityOnHand()
                        > product.getReorderLevel())
                .toList();
        Product product = products.get((int) (sequence.incrementAndGet() % products.size()));
        var stock = stockService.adjust(
                Objects.requireNonNull(product.getId()),
                StockChangeType.IN,
                1,
                "Performance adjustment " + sequence.get());
        return Map.of(
                "productId", Objects.requireNonNull(product.getId()),
                "quantity", stock.getQuantityOnHand());
    }

    @PostMapping("/suppliers")
    Map<String, Object> suppliers(@RequestHeader("X-Performance-Token") String token) {
        authorizeRunner(token);
        List<Supplier> suppliers = supplierService.listAll();
        Supplier supplier = suppliers.get((int) (sequence.incrementAndGet() % suppliers.size()));
        return Map.of(
                "count",
                suppliers.size(),
                "supplierId",
                Objects.requireNonNull(supplier.getId()),
                "productOffers",
                supplierService
                        .productsForSupplier(Objects.requireNonNull(supplier.getId()))
                        .size());
    }

    @PostMapping("/review-alert")
    Map<String, Object> reviewAlert(@RequestHeader("X-Performance-Token") String token) {
        authorizeRunner(token);
        List<LowStockAlert> alerts = alertService.history().stream()
                .filter(candidate -> !candidate.isResolved())
                .toList();
        if (alerts.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "No low-stock alert.");
        }
        Long id = Objects.requireNonNull(
                alerts.get((int) (sequence.incrementAndGet() % alerts.size())).getId());
        // Serialize only reviews of the same fixture, reloading state after any preceding review commits.
        synchronized (alertLocks.computeIfAbsent(id, ignored -> new Object())) {
            LowStockAlert alert = alertService.findById(id);
            LowStockAlert reviewed = alert.isAcknowledged() ? alertService.reopen(id) : alertService.acknowledge(id);
            return Map.of("alertId", id, "acknowledged", reviewed.isAcknowledged(), "reviewedAt", Instant.now());
        }
    }

    @PostMapping("/approve-account")
    Map<String, Object> approveAccount(@RequestHeader("X-Performance-Token") String token) {
        authorizeRunner(token);
        String email = "perf-approval-%d@example.test".formatted(sequence.incrementAndGet());
        if (!accountService.register(email, "Performance123!", Set.of("WAREHOUSE_STAFF"))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Synthetic approval fixture already exists.");
        }
        var pending = approvalService.pendingAccounts(email).getFirst();
        var result = approvalService
                .decide(DecisionAction.APPROVE, List.of(new AccountDecision(pending.accountId(), Set.of("USER"))))
                .getFirst();
        return Map.of(
                "email", email,
                "outcome", result.outcome().name(),
                "notificationSent", result.notificationSent());
    }

    private void authorizeRunner(String token) {
        if (!runnerToken.equals(token)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Invalid performance runner token.");
        }
    }
}
