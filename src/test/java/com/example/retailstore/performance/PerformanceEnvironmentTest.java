package com.example.retailstore.performance;

import static org.assertj.core.api.Assertions.assertThat;

import ch.martinelli.oss.testcontainers.mailpit.MailpitContainer;
import com.example.retailstore.catalog.ProductService;
import com.example.retailstore.security.AccountApprovalService;
import com.example.retailstore.security.UserAccountRepository;
import com.example.retailstore.stock.StockService;
import com.example.retailstore.suppliers.SupplierService;
import io.gatling.app.Gatling$;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("performance")
@Import({PerformanceContainersConfig.class, PerformanceDataSeeder.class})
@EnabledIfSystemProperty(named = "performance.enabled", matches = "true")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PerformanceEnvironmentTest {

    @LocalServerPort
    private int port;

    @Autowired
    private PerformanceDataSeeder seeder;

    @Autowired
    private UserAccountRepository accountRepository;

    @Autowired
    private ProductService productService;

    @Autowired
    private StockService stockService;

    @Autowired
    private SupplierService supplierService;

    @Autowired
    private AccountApprovalService approvalService;

    @Autowired
    private MailpitContainer mailpit;

    @Autowired
    private MockMvcTester mockMvcTester;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    @Order(1)
    @WithMockUser(roles = "ADMIN")
    void freshEnvironmentSeedsAndReportsReady() throws Exception {
        PerformanceDataSeeder.SeedSummary first = seeder.seed();
        PerformanceDataSeeder.SeedSummary repeated = seeder.seed();

        mockMvcTester.get().uri("/actuator/health").assertThat().hasStatusOk();
        assertThat(jdbcClient.sql("SHOW max_connections").query(Integer.class).single())
                .as("PostgreSQL capacity for two 60-connection pools and dedicated notification listeners")
                .isEqualTo(200);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(mailpit.getHttpUrl()))
                .GET()
                .build();
        assertThat(HttpClient.newHttpClient()
                        .send(request, HttpResponse.BodyHandlers.discarding())
                        .statusCode())
                .isEqualTo(200);

        assertThat(repeated).isEqualTo(first);
        assertThat(first).isEqualTo(new PerformanceDataSeeder.SeedSummary(25, 24, 24, 6, 20));
        assertThat(accountRepository.count()).isEqualTo(25);
        assertThat(productService.listAll()).hasSize(24);
        assertThat(stockService.listAll()).hasSize(24);
        assertThat(supplierService.listAll()).hasSize(6);
        SecurityContextHolder.getContext()
                .setAuthentication(new UsernamePasswordAuthenticationToken(
                        "perf-admin@example.test", "unused", List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        assertThat(approvalService.pendingAccounts("")).hasSize(20);
    }

    @Test
    @Order(2)
    @WithMockUser(roles = "ADMIN")
    void protocolLoadFoundationRunsAndWritesReports() throws Exception {
        seeder.seed();
        System.setProperty("performance.baseUrl", "http://localhost:" + port);
        PerformanceRunConfiguration configuration = PerformanceRunConfiguration.fromSystemProperties();
        System.setProperty("performance.runnerToken", configuration.runnerToken());
        System.setProperty("performance.users", Integer.toString(configuration.users()));
        System.setProperty(
                "performance.rampSeconds", Long.toString(configuration.ramp().toSeconds()));
        System.setProperty(
                "performance.durationSeconds",
                Long.toString(configuration.steadyState().toSeconds()));
        System.setProperty("performance.p95Ms", Integer.toString(configuration.p95LimitMs()));
        System.setProperty("performance.p99Ms", Integer.toString(configuration.p99LimitMs()));
        Path results = Path.of("target", "performance-gatling");

        int exitCode = Gatling$.MODULE$.fromArgs(
                new String[] {"-s", WholeApplicationSimulation.class.getName(), "-rf", results.toString()});

        Path report = PerformanceReportWriter.write(results, configuration, exitCode);
        assertThat(exitCode).isZero();
        assertThat(report.resolve("summary.json")).exists();
        assertThat(report.resolve("summary.html")).exists();
    }

    @Test
    @Order(3)
    void playwrightVaadinSmokePasses() throws Exception {
        seeder.seed();
        Path reportRoot = Path.of("target", "performance-reports");
        Path browserReport = reportRoot.resolve("playwright");
        Path summary = browserReport.resolve("summary.json");
        Path trace = browserReport.resolve("trace.zip");
        Files.createDirectories(browserReport);
        Files.deleteIfExists(summary);
        Files.deleteIfExists(trace);
        Process process;
        boolean completed = false;
        boolean browserPassed;
        String failure = "Playwright dependency setup failed; see playwright/install.log if available.";
        try {
            ensurePlaywrightDependency(browserReport.resolve("install.log"));
            failure = "Browser process did not start.";
            process = new ProcessBuilder(
                            "node",
                            "src/test/javascript/performance/vaadin-smoke.mjs",
                            "http://localhost:" + port,
                            reportRoot.toString())
                    .redirectErrorStream(true)
                    .redirectOutput(browserReport.resolve("process.log").toFile())
                    .start();

            failure = "Browser process was interrupted.";
            try {
                completed = process.waitFor(120, TimeUnit.SECONDS);
                if (!completed) {
                    failure = "Browser process timed out.";
                } else if (process.exitValue() != 0) {
                    failure = "Browser process exited with code " + process.exitValue() + ".";
                } else if (!Files.exists(trace)) {
                    failure = "Browser trace is missing.";
                } else {
                    failure = "";
                }
            } finally {
                if (!completed) {
                    terminateBrowserTree(process);
                }
            }
        } finally {
            browserPassed = PerformanceReportWriter.addPlaywrightResult(summary, failure);
        }

        assertThat(completed).as("Browser process completed before timeout").isTrue();
        assertThat(process.exitValue()).isZero();
        assertThat(browserPassed).as("Browser smoke passed; see %s", summary).isTrue();
        assertThat(trace).exists();
    }

    private static void ensurePlaywrightDependency(Path installLog) throws Exception {
        if (Files.isRegularFile(Path.of("node_modules", "playwright", "package.json"))) {
            return;
        }
        ProcessBuilder builder = new ProcessBuilder(npmExecutable(), "ci", "--include=dev")
                .redirectErrorStream(true)
                .redirectOutput(installLog.toFile());
        Process install = builder.start();
        if (!install.waitFor(180, TimeUnit.SECONDS)) {
            install.destroyForcibly();
            throw new IllegalStateException("npm ci timed out while restoring Playwright; see " + installLog);
        }
        assertThat(install.exitValue())
                .as("npm ci restored Playwright dependency; see %s", installLog)
                .isZero();
    }

    private static String npmExecutable() {
        return System.getProperty("os.name").toLowerCase().contains("windows") ? "npm.cmd" : "npm";
    }

    private static void terminateBrowserTree(Process process) {
        List<ProcessHandle> descendants = process.descendants().toList();
        descendants.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        // Wait for all owned processes even when the original wait was interrupted.
        CompletableFuture<?>[] exits = Stream.concat(
                        descendants.stream().map(ProcessHandle::onExit), Stream.of(process.onExit()))
                .toArray(CompletableFuture<?>[]::new);
        CompletableFuture.allOf(exits).orTimeout(10, TimeUnit.SECONDS).join();
    }
}
