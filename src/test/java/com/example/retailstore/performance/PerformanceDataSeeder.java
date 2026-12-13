package com.example.retailstore.performance;

import com.example.retailstore.catalog.Product;
import com.example.retailstore.catalog.ProductService;
import com.example.retailstore.security.AccountService;
import com.example.retailstore.security.UserAccountRepository;
import com.example.retailstore.stock.StockService;
import com.example.retailstore.suppliers.Supplier;
import com.example.retailstore.suppliers.SupplierService;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Seeds deterministic synthetic records into a clean performance database. */
@Component
public class PerformanceDataSeeder {

    private static final String PREFIX = "perf-";

    private final AtomicBoolean seeded = new AtomicBoolean();
    private @Nullable SeedSummary seedSummary;
    private final AccountService accountService;
    private final UserAccountRepository accountRepository;
    private final ProductService productService;
    private final StockService stockService;
    private final SupplierService supplierService;

    /** Dependencies used by the isolated seed fixture. */
    public PerformanceDataSeeder(
            AccountService accountService,
            UserAccountRepository accountRepository,
            ProductService productService,
            StockService stockService,
            SupplierService supplierService) {
        this.accountService = accountService;
        this.accountRepository = accountRepository;
        this.productService = productService;
        this.stockService = stockService;
        this.supplierService = supplierService;
    }

    /** Seeds exactly once and fails rather than combining with unexpected existing data. */
    @Transactional
    public SeedSummary seed() {
        if (seeded.get()) {
            return Objects.requireNonNull(seedSummary);
        }
        assertCleanDatabase();

        seedAccounts();
        List<Product> products = seedProductsAndStock();
        List<Supplier> suppliers = seedSuppliers();
        seedSupplierProducts(products, suppliers);
        seedPendingAccounts();

        SeedSummary summary = verifySeed();
        seedSummary = summary;
        seeded.set(true);
        return summary;
    }

    private void assertCleanDatabase() {
        if (accountRepository.count() != 0
                || !productService.listAll().isEmpty()
                || !supplierService.listAll().isEmpty()
                || !stockService.listAll().isEmpty()) {
            throw new IllegalStateException("Performance database must be empty before seeding.");
        }
    }

    private void seedAccounts() {
        accountService.onboard(PREFIX + "admin@example.test", "Performance123!", Set.of("ADMIN"));
        accountService.onboard(PREFIX + "inventory@example.test", "Performance123!", Set.of("INVENTORY_MANAGER"));
        accountService.onboard(PREFIX + "warehouse@example.test", "Performance123!", Set.of("WAREHOUSE_STAFF"));
        accountService.onboard(PREFIX + "purchasing@example.test", "Performance123!", Set.of("PURCHASING_MANAGER"));
        accountService.onboard(PREFIX + "user@example.test", "Performance123!", Set.of("USER"));
    }

    private List<Product> seedProductsAndStock() {
        return IntStream.rangeClosed(1, 24)
                .mapToObj(index -> {
                    boolean lowStock = index % 2 == 0;
                    int initialStock = lowStock ? index % 3 + 1 : 50 + index;
                    int reorderLevel = lowStock ? initialStock : 5;
                    return productService.save(
                            "PERF-%03d".formatted(index),
                            "Performance Product %03d".formatted(index),
                            "Category " + (index % 4 + 1),
                            "Synthetic performance fixture",
                            BigDecimal.valueOf(5 + index).movePointLeft(2),
                            reorderLevel,
                            initialStock);
                })
                .toList();
    }

    private List<Supplier> seedSuppliers() {
        var previous = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(
                        PREFIX + "admin@example.test", "unused", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        try {
            return IntStream.rangeClosed(1, 6)
                    .mapToObj(index -> supplierService.create(
                            "Performance Supplier %02d".formatted(index),
                            "Performance Contact " + index,
                            "supplier-%02d@example.test".formatted(index),
                            "",
                            "Synthetic performance address",
                            "Generated for performance testing"))
                    .toList();
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private void seedSupplierProducts(List<Product> products, List<Supplier> suppliers) {
        var previous = SecurityContextHolder.getContext().getAuthentication();
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(
                        PREFIX + "admin@example.test", "unused", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        try {
            for (int productIndex = 0; productIndex < products.size(); productIndex++) {
                Supplier supplier = suppliers.get(productIndex % suppliers.size());
                Product product = products.get(productIndex);
                supplierService.associateProduct(
                        Objects.requireNonNull(supplier.getId()),
                        Objects.requireNonNull(product.getId()),
                        "PERF-SUP-%03d".formatted(productIndex + 1),
                        productIndex % 12 + 1);
            }
        } finally {
            SecurityContextHolder.getContext().setAuthentication(previous);
        }
    }

    private void seedPendingAccounts() {
        for (int index = 1; index <= 20; index++) {
            boolean created = accountService.register(
                    PREFIX + "pending-%03d@example.test".formatted(index), "Performance123!", Set.of("USER"));
            if (!created) {
                throw new IllegalStateException("Pending account fixture could not be created.");
            }
        }
    }

    private SeedSummary verifySeed() {
        long accounts = accountRepository.count();
        int products = productService.listAll().size();
        int stocks = stockService.listAll().size();
        int suppliers = supplierService.listAll().size();
        if (accounts != 25 || products != 24 || stocks != 24 || suppliers != 6) {
            throw new IllegalStateException(
                    "Performance seed verification failed: accounts=%d products=%d stocks=%d suppliers=%d"
                            .formatted(accounts, products, stocks, suppliers));
        }
        return new SeedSummary(accounts, products, stocks, suppliers, 20);
    }

    /** Verifiable counts for the deterministic performance fixture. */
    public record SeedSummary(long accounts, int products, int stocks, int suppliers, int pendingAccounts) {}
}
