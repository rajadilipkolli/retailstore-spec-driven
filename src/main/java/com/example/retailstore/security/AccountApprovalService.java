package com.example.retailstore.security;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Performs administrator account decisions and their post-commit notifications. */
@Service
public class AccountApprovalService {

    public static final Set<String> ASSIGNABLE_ROLES =
            Set.of("USER", "ADMIN", "INVENTORY_MANAGER", "WAREHOUSE_STAFF", "PURCHASING_MANAGER");

    private static final Logger LOG = LoggerFactory.getLogger(AccountApprovalService.class);

    private final UserAccountRepository accountRepository;
    private final EmailSender emailSender;
    private final TransactionTemplate decisionTransaction;

    /** Dependencies for account decisions and notification delivery. */
    public AccountApprovalService(
            UserAccountRepository accountRepository,
            EmailSender emailSender,
            PlatformTransactionManager transactionManager) {
        this.accountRepository = accountRepository;
        this.emailSender = emailSender;
        this.decisionTransaction = new TransactionTemplate(transactionManager);
        this.decisionTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Returns pending accounts whose email or requested roles match the search text. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<PendingAccount> pendingAccounts(String search) {
        String normalizedSearch = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        return accountRepository.findAllByApprovalStatusOrderByCreatedAtDesc(AccountStatus.PENDING).stream()
                .filter(account -> normalizedSearch.isBlank()
                        || account.getEmail().toLowerCase(Locale.ROOT).contains(normalizedSearch)
                        || account.getRoles().stream()
                                .anyMatch(role -> role.toLowerCase(Locale.ROOT).contains(normalizedSearch)))
                .map(account -> new PendingAccount(
                        Objects.requireNonNull(account.getId()), account.getEmail(), account.getRoles()))
                .toList();
    }

    /** Returns decisions whose email delivery failed and is available for retry. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<FailedNotification> failedNotifications() {
        return accountRepository.findAllByNotificationStatusOrderByUpdatedAtDesc(NotificationStatus.FAILED).stream()
                .map(account -> new FailedNotification(
                        Objects.requireNonNull(account.getId()), account.getEmail(), account.getApprovalStatus()))
                .toList();
    }

    /** Processes each selected account independently, committing its decision before attempting email delivery. */
    @PreAuthorize("hasRole('ADMIN')")
    public List<DecisionResult> decide(DecisionAction action, List<AccountDecision> decisions) {
        return decisions.stream().map(decision -> decideOne(action, decision)).toList();
    }

    private DecisionResult decideOne(DecisionAction action, AccountDecision decision) {
        if (action == DecisionAction.APPROVE) {
            if (decision.roles().isEmpty()) {
                return DecisionResult.invalid(decision.accountId(), "At least one role is required.");
            }
            if (!ASSIGNABLE_ROLES.containsAll(decision.roles())) {
                return DecisionResult.invalid(decision.accountId(), "One or more selected roles are invalid.");
            }
        }

        DecidedAccount decided;
        try {
            decided = Objects.requireNonNull(decisionTransaction.execute(status -> {
                UserAccount account =
                        accountRepository.findById(decision.accountId()).orElseThrow(AccountStateChangedException::new);
                if (account.getApprovalStatus() != AccountStatus.PENDING) {
                    throw new AccountStateChangedException();
                }
                if (action == DecisionAction.APPROVE) {
                    account.approve(decision.roles());
                } else {
                    account.reject();
                }
                accountRepository.save(account);
                accountRepository.flush();
                return new DecidedAccount(account.getEmail(), account.getApprovalStatus());
            }));
        } catch (AccountStateChangedException | OptimisticLockingFailureException exception) {
            return DecisionResult.stale(decision.accountId());
        } catch (IllegalArgumentException | IllegalStateException exception) {
            return DecisionResult.invalid(
                    decision.accountId(),
                    Objects.requireNonNullElse(exception.getMessage(), "The account decision is invalid."));
        }

        boolean notificationSent = sendDecisionEmail(decided);
        markNotificationStatus(decision.accountId(), notificationSent);
        return new DecisionResult(
                decision.accountId(),
                decided.email(),
                action == DecisionAction.APPROVE ? DecisionOutcome.APPROVED : DecisionOutcome.REJECTED,
                notificationSent ? "Decision saved and email sent." : "Decision saved; email delivery failed.",
                notificationSent);
    }

    /** Retries notification delivery for one decided account. */
    @PreAuthorize("hasRole('ADMIN')")
    public boolean retryNotification(Long accountId) {
        DecidedAccount decided = Objects.requireNonNull(decisionTransaction.execute(status -> {
            UserAccount account = accountRepository.findById(accountId).orElseThrow();
            if (account.getNotificationStatus() == NotificationStatus.SENT) {
                throw new AlreadySentException();
            }
            if (account.getNotificationStatus() != NotificationStatus.FAILED) {
                throw new IllegalArgumentException("No failed notification exists for this account.");
            }
            return new DecidedAccount(account.getEmail(), account.getApprovalStatus());
        }));
        boolean sent = sendDecisionEmail(decided);
        if (sent) {
            markNotificationStatus(accountId, true);
        }
        return sent;
    }

    private boolean sendDecisionEmail(DecidedAccount decided) {
        try {
            if (decided.status() == AccountStatus.APPROVED) {
                emailSender.sendAccountApproved(decided.email());
            } else if (decided.status() == AccountStatus.REJECTED) {
                emailSender.sendAccountRejected(decided.email());
            } else {
                throw new IllegalStateException("Pending accounts do not have decision notifications.");
            }
            return true;
        } catch (RuntimeException exception) {
            LOG.warn("Account decision email delivery failed for {}: {}", decided.email(), exception.getMessage());
            return false;
        }
    }

    private void markNotificationStatus(Long accountId, boolean sent) {
        decisionTransaction.executeWithoutResult(status -> {
            UserAccount account = accountRepository.findById(accountId).orElseThrow();
            account.notificationSent(sent);
            accountRepository.save(account);
        });
    }

    /** Pending account data exposed to the administrative view. */
    public record PendingAccount(Long accountId, String email, Set<String> roles) {}

    /** Failed notification data exposed for administrative retry. */
    public record FailedNotification(Long accountId, String email, AccountStatus status) {}

    /** Administrative decision selected for one pending account. */
    public record AccountDecision(Long accountId, Set<String> roles) {}

    /** One selected batch action. */
    public enum DecisionAction {
        APPROVE,
        DENY
    }

    /** Result category for one selected account. */
    public enum DecisionOutcome {
        APPROVED,
        REJECTED,
        INVALID,
        STALE,
        NOTIFICATION_SENT,
        NOTIFICATION_FAILED
    }

    /** Per-account result returned to the UI. */
    public record DecisionResult(
            Long accountId, String email, DecisionOutcome outcome, String message, boolean notificationSent) {
        static DecisionResult invalid(Long accountId, String message) {
            return new DecisionResult(accountId, "", DecisionOutcome.INVALID, message, false);
        }

        static DecisionResult stale(Long accountId) {
            return new DecisionResult(
                    accountId, "", DecisionOutcome.STALE, "The account status changed. The list will refresh.", false);
        }
    }

    static final class AlreadySentException extends IllegalArgumentException {
        AlreadySentException() {
            super("Notification email was already sent.");
        }
    }

    private record DecidedAccount(String email, AccountStatus status) {}

    private static final class AccountStateChangedException extends IllegalStateException {}
}
