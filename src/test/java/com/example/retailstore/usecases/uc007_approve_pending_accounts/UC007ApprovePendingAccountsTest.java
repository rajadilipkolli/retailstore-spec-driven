package com.example.retailstore.usecases.uc007_approve_pending_accounts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.martinelli.oss.testcontainers.mailpit.MailpitContainer;
import com.example.retailstore.security.AccountApprovalService;
import com.example.retailstore.security.AccountApprovalService.AccountDecision;
import com.example.retailstore.security.AccountApprovalService.DecisionAction;
import com.example.retailstore.security.AccountApprovalService.DecisionOutcome;
import com.example.retailstore.security.AccountApprovalService.PendingAccount;
import com.example.retailstore.security.AccountApprovalView;
import com.example.retailstore.security.AccountService;
import com.example.retailstore.security.AccountStatus;
import com.example.retailstore.security.EmailSender;
import com.example.retailstore.security.NotificationStatus;
import com.example.retailstore.security.UserAccount;
import com.example.retailstore.security.UserAccountRepository;
import com.example.retailstore.usecases.TestcontainersConfig;
import com.vaadin.browserless.SpringBrowserlessTest;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.H2;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.textfield.TextField;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithAnonymousUser;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@Import(TestcontainersConfig.class)
@ActiveProfiles("test")
class UC007ApprovePendingAccountsTest extends SpringBrowserlessTest {

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountApprovalService approvalService;

    @Autowired
    private UserAccountRepository accountRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private MailpitContainer mailpit;

    @BeforeEach
    void clearAccounts() {
        accountRepository.deleteAllInBatch();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void mainFlow_adminSelectsAndApprovesPendingAccount() throws Exception {
        Long accountId = register("pending@example.com", "registered-password", Set.of("WAREHOUSE_STAFF"));
        navigate(AccountApprovalView.class);

        assertThat(find(H2.class).single().getText()).isEqualTo("Pending Accounts");
        @SuppressWarnings("unchecked")
        Grid<PendingAccount> grid = (Grid<PendingAccount>) find(Grid.class).first();
        Set<PendingAccount> pending = Set.copyOf(approvalService.pendingAccounts(""));
        grid.asMultiSelect().updateSelection(pending, Set.of());
        find(Button.class).all().stream()
                .filter(button -> button.getText().equals("Approve selected"))
                .findFirst()
                .orElseThrow()
                .click();

        UserAccount approved = accountRepository.findById(accountId).orElseThrow();
        assertThat(approved.getApprovalStatus()).isEqualTo(AccountStatus.APPROVED);
        assertThat(approved.isOnboarded()).isTrue();
        assertThat(approved.getRoles()).containsExactly("WAREHOUSE_STAFF");
        assertThat(passwordEncoder.matches("registered-password", approved.getPasswordHash()))
                .isTrue();
        try (HttpClient client = HttpClient.newHttpClient()) {
            JsonNode messages = mailpitGet(client, "/api/v1/messages");
            String messageId = messages.required("messages")
                    .valueStream()
                    .filter(message ->
                            message.required("Subject").asString().equals("Your Retail Store account was approved"))
                    .filter(message -> message.required("To")
                            .valueStream()
                            .anyMatch(address ->
                                    address.required("Address").asString().equals(approved.getEmail())))
                    .findFirst()
                    .orElseThrow()
                    .required("ID")
                    .asString();
            JsonNode message = mailpitGet(client, "/api/v1/message/" + messageId);
            assertThat(message.required("Text").asString())
                    .contains("Your Retail Store account is now approved.")
                    .doesNotContain("registered-password", approved.getPasswordHash());
            assertThat(message.required("HTML").asString())
                    .doesNotContain("registered-password", approved.getPasswordHash());
        }
        assertThat(descendants(find(AccountApprovalView.class).single())
                        .filter(Paragraph.class::isInstance)
                        .map(Paragraph.class::cast)
                        .map(Paragraph::getText))
                .anyMatch(text -> text.contains("APPROVED"));
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void mainFlow_adminSearchesByEmailAndRequestedRole() {
        register("alpha@example.com", "password", Set.of("USER"));
        register("beta@example.com", "password", Set.of("PURCHASING_MANAGER"));

        assertThat(approvalService.pendingAccounts("alpha@"))
                .extracting(item -> item.email())
                .containsExactly("alpha@example.com");
        assertThat(approvalService.pendingAccounts("purchasing"))
                .extracting(item -> item.email())
                .containsExactly("beta@example.com");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void af1_emptySearchAndNoSelectionChangeNoState() {
        Long accountId = register("pending@example.com", "password", Set.of("WAREHOUSE_STAFF"));
        navigate(AccountApprovalView.class);
        TextField search = find(TextField.class).single();

        search.setValue("missing@example.com");

        assertThat(approvalService.pendingAccounts("missing@example.com")).isEmpty();
        assertThat(accountRepository.findById(accountId).orElseThrow().getApprovalStatus())
                .isEqualTo(AccountStatus.PENDING);
        assertThat(find(Button.class).all().stream()
                        .filter(button -> button.getText().equals("Approve selected"))
                        .findFirst()
                        .orElseThrow()
                        .isEnabled())
                .isFalse();
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void af2_approvalWithoutRoleLeavesAccountPending() {
        Long accountId = register("invalid-role@example.com", "password", Set.of("WAREHOUSE_STAFF"));

        var results = approvalService.decide(DecisionAction.APPROVE, List.of(new AccountDecision(accountId, Set.of())));

        assertThat(results)
                .singleElement()
                .extracting(result -> result.outcome())
                .isEqualTo(DecisionOutcome.INVALID);
        assertThat(accountRepository.findById(accountId).orElseThrow().getApprovalStatus())
                .isEqualTo(AccountStatus.PENDING);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void af3_staleApprovalAndRejectedAccountAreNotOverwritten() {
        Long accountId = register("stale@example.com", "password", Set.of("WAREHOUSE_STAFF"));
        approvalService.decide(
                DecisionAction.APPROVE, List.of(new AccountDecision(accountId, Set.of("INVENTORY_MANAGER"))));

        var staleResult = approvalService.decide(
                DecisionAction.DENY, List.of(new AccountDecision(accountId, Set.of("WAREHOUSE_STAFF"))));

        assertThat(staleResult)
                .singleElement()
                .extracting(result -> result.outcome())
                .isEqualTo(DecisionOutcome.STALE);
        assertThat(accountRepository.findById(accountId).orElseThrow().getApprovalStatus())
                .isEqualTo(AccountStatus.APPROVED);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void af4_emailFailurePersistsDecisionAndCanBeRetried() {
        Long accountId = register("email@example.com", "password", Set.of("WAREHOUSE_STAFF"));
        AtomicInteger deliveryAttempts = new AtomicInteger();
        EmailSender sender = new EmailSender() {
            @Override
            public void sendPasswordReset(String recipient, String resetUrl) {}

            @Override
            public void sendAccountApproved(String recipient) {
                if (deliveryAttempts.incrementAndGet() == 1) {
                    throw new IllegalStateException("Mail unavailable");
                }
            }
        };
        var service = new AccountApprovalService(accountRepository, sender, transactionManager);

        var results = service.decide(
                DecisionAction.APPROVE, List.of(new AccountDecision(accountId, Set.of("WAREHOUSE_STAFF"))));

        assertThat(results)
                .singleElement()
                .extracting(result -> result.notificationSent())
                .isEqualTo(false);
        assertThat(accountRepository.findById(accountId).orElseThrow().getApprovalStatus())
                .isEqualTo(AccountStatus.APPROVED);
        assertThat(accountRepository.findById(accountId).orElseThrow().getNotificationStatus())
                .isEqualTo(NotificationStatus.FAILED);
        assertThat(service.failedNotifications())
                .extracting(item -> item.accountId())
                .containsExactly(accountId);

        UserAccount account = accountRepository.findById(accountId).orElseThrow();
        account.update(passwordEncoder.encode("updated-password"), account.getRoles(), account.isOnboarded());
        accountRepository.saveAndFlush(account);
        assertThat(service.failedNotifications())
                .extracting(item -> item.accountId())
                .containsExactly(accountId);

        assertThat(service.retryNotification(accountId)).isTrue();
        assertThat(accountRepository.findById(accountId).orElseThrow().getNotificationStatus())
                .isEqualTo(NotificationStatus.SENT);

        assertThatThrownBy(() -> service.retryNotification(accountId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Notification email was already sent.");
        assertThat(deliveryAttempts).hasValue(2);
    }

    @Test
    @WithMockUser(roles = "WAREHOUSE_STAFF")
    void af5_nonAdminCannotDecideAccounts() {
        Long accountId = register("unauthorized@example.com", "password", Set.of("WAREHOUSE_STAFF"));

        assertThatThrownBy(() -> approvalService.decide(
                        DecisionAction.APPROVE, List.of(new AccountDecision(accountId, Set.of("USER")))))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(accountRepository.findById(accountId).orElseThrow().getApprovalStatus())
                .isEqualTo(AccountStatus.PENDING);
    }

    @Test
    @WithAnonymousUser
    void af5_anonymousFlowNavigationIsDenied() {
        assertThatThrownBy(() -> navigate(AccountApprovalView.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("LoginView");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br01_br09_bulkDecisionsAreIndependentAndRejectedCannotAuthenticate() {
        Long validId = register("valid@example.com", "password", Set.of("USER"));
        Long invalidId = register("invalid@example.com", "password", Set.of("WAREHOUSE_STAFF"));
        Long rejectedId = register("rejected@example.com", "password", Set.of("USER"));

        var approveResults = approvalService.decide(
                DecisionAction.APPROVE,
                List.of(new AccountDecision(validId, Set.of("USER")), new AccountDecision(invalidId, Set.of())));
        var rejectResults =
                approvalService.decide(DecisionAction.DENY, List.of(new AccountDecision(rejectedId, Set.of("USER"))));

        assertThat(approveResults)
                .extracting(result -> result.outcome())
                .containsExactly(DecisionOutcome.APPROVED, DecisionOutcome.INVALID);
        assertThat(rejectResults)
                .singleElement()
                .extracting(result -> result.outcome())
                .isEqualTo(DecisionOutcome.REJECTED);
        assertThat(accountRepository.findById(rejectedId).orElseThrow().getApprovalStatus())
                .isEqualTo(AccountStatus.REJECTED);
        assertThatThrownBy(() -> accountService.loadUserByUsername("rejected@example.com"))
                .isInstanceOf(UsernameNotFoundException.class);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void br06_approvedAccountRetainsRegisteredPasswordAndCanAuthenticate() {
        Long accountId = register("approved@example.com", "original-password", Set.of("USER"));
        String originalHash =
                accountRepository.findById(accountId).orElseThrow().getPasswordHash();

        approvalService.decide(
                DecisionAction.APPROVE, List.of(new AccountDecision(accountId, Set.of("INVENTORY_MANAGER", "USER"))));

        UserAccount approved = accountRepository.findById(accountId).orElseThrow();
        assertThat(approved.getPasswordHash()).isEqualTo(originalHash);
        assertThat(accountService.loadUserByUsername("approved@example.com").getAuthorities())
                .extracting(Object::toString)
                .contains("ROLE_USER", "ROLE_INVENTORY_MANAGER");
    }

    private JsonNode mailpitGet(HttpClient client, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(mailpit.getHttpUrl() + path))
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as("GET %s", path).isEqualTo(200);
        return JsonMapper.shared().readTree(response.body());
    }

    private Long register(String email, String password, Set<String> roles) {
        assertThat(accountService.register(email, password, roles)).isTrue();
        return Objects.requireNonNull(
                accountRepository.findByEmail(email).orElseThrow().getId());
    }

    private Stream<Component> descendants(Component component) {
        return Stream.concat(Stream.of(component), component.getChildren().flatMap(this::descendants));
    }
}
