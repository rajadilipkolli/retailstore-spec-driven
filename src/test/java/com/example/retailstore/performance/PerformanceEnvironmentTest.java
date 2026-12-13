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
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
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

    @Test
    @Order(1)
    @WithMockUser(roles = "ADMIN")
    void freshEnvironmentSeedsAndReportsReady() throws Exception {
        PerformanceDataSeeder.SeedSummary first = seeder.seed();
        PerformanceDataSeeder.SeedSummary repeated = seeder.seed();

        mockMvcTester.get().uri("/actuator/health").assertThat().hasStatusOk();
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
        Path log = reportRoot.resolve("playwright").resolve("process.log");
        Objects.requireNonNull(log.getParent()).toFile().mkdirs();
        Process process = new ProcessBuilder(
                        "node",
                        "src/test/javascript/performance/vaadin-smoke.mjs",
                        "http://localhost:" + port,
                        reportRoot.toString())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();

        assertThat(process.waitFor(120, TimeUnit.SECONDS)).isTrue();
        assertThat(process.exitValue()).isZero();
        PerformanceReportWriter.addPlaywrightResult(
                reportRoot.resolve("playwright").resolve("summary.json"));
        assertThat(reportRoot.resolve("playwright").resolve("trace.zip")).exists();
    }
}
