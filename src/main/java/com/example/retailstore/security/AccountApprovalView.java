package com.example.retailstore.security;

import com.example.retailstore.security.AccountApprovalService.AccountDecision;
import com.example.retailstore.security.AccountApprovalService.AlreadySentException;
import com.example.retailstore.security.AccountApprovalService.DecisionAction;
import com.example.retailstore.security.AccountApprovalService.DecisionResult;
import com.example.retailstore.security.AccountApprovalService.FailedNotification;
import com.example.retailstore.security.AccountApprovalService.PendingAccount;
import com.example.retailstore.shared.ui.NavigationPanel;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.combobox.MultiSelectComboBox;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.H2;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.value.ValueChangeMode;
import com.vaadin.flow.router.Route;
import jakarta.annotation.security.RolesAllowed;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** ADMIN workflow for approving or rejecting pending user registrations. */
@Route("admin/account-approvals")
@RolesAllowed("ADMIN")
public class AccountApprovalView extends VerticalLayout {

    private final AccountApprovalService approvalService;
    private final TextField searchField = new TextField("Search email or requested role");
    private final Grid<PendingAccount> pendingGrid = new Grid<>(PendingAccount.class, false);
    private final Grid<FailedNotification> retryGrid = new Grid<>(FailedNotification.class, false);
    private final Button approveButton = new Button("Approve selected");
    private final Button denyButton = new Button("Deny selected");
    private final Paragraph emptyState = new Paragraph("No pending accounts match the current search.");
    private final VerticalLayout results = new VerticalLayout();
    private final Map<Long, Set<String>> assignedRoles = new HashMap<>();

    /** Creates the pending-account review workflow. */
    public AccountApprovalView(AccountApprovalService approvalService) {
        this.approvalService = approvalService;
        setSpacing(true);
        setPadding(true);

        configureSearch();
        configurePendingGrid();
        configureRetryGrid();
        configureActions();
        refresh();

        VerticalLayout content = new VerticalLayout(
                new H2("Pending Accounts"),
                searchField,
                actionBar(),
                emptyState,
                pendingGrid,
                results,
                new H3("Failed email notifications"),
                retryGrid);
        content.setWidthFull();
        HorizontalLayout layout = new HorizontalLayout(new NavigationPanel(), content);
        layout.addClassName("account-approval-layout");
        layout.setWidthFull();
        layout.setFlexGrow(1, content);
        add(layout);
    }

    private void configureSearch() {
        searchField.setClearButtonVisible(true);
        searchField.setValueChangeMode(ValueChangeMode.EAGER);
        searchField.addValueChangeListener(event -> refresh());
    }

    private void configurePendingGrid() {
        pendingGrid.setSelectionMode(Grid.SelectionMode.MULTI);
        pendingGrid.addColumn(PendingAccount::email).setHeader("Email").setSortable(true);
        pendingGrid
                .addColumn(account -> String.join(", ", account.roles()))
                .setHeader("Requested roles")
                .setSortable(true);
        pendingGrid.addComponentColumn(this::roleEditor).setHeader("Approved roles");
        pendingGrid.asMultiSelect().addValueChangeListener(event -> updateActionState());
    }

    private MultiSelectComboBox<String> roleEditor(PendingAccount account) {
        MultiSelectComboBox<String> roles = new MultiSelectComboBox<>(
                "Roles",
                AccountApprovalService.ASSIGNABLE_ROLES.stream().sorted().toList());
        Set<String> selection = assignedRoles.getOrDefault(account.accountId(), account.roles());
        roles.setValue(selection);
        roles.setWidthFull();
        roles.addValueChangeListener(event -> assignedRoles.put(account.accountId(), event.getValue()));
        assignedRoles.put(account.accountId(), selection);
        return roles;
    }

    private void configureRetryGrid() {
        retryGrid.addColumn(FailedNotification::email).setHeader("Email").setSortable(true);
        retryGrid.addColumn(FailedNotification::status).setHeader("Decision");
        retryGrid.addComponentColumn(notification -> {
            Button retry = new Button("Retry email");
            retry.addClickListener(event -> retryNotification(notification));
            return retry;
        });
    }

    private void configureActions() {
        approveButton.addThemeVariants(ButtonVariant.PRIMARY);
        denyButton.addThemeVariants(ButtonVariant.ERROR);
        approveButton.addClickListener(event -> decide(DecisionAction.APPROVE));
        denyButton.addClickListener(event -> decide(DecisionAction.DENY));
        updateActionState();
    }

    private HorizontalLayout actionBar() {
        HorizontalLayout actions = new HorizontalLayout(approveButton, denyButton);
        actions.addClassName("account-approval-actions");
        return actions;
    }

    private void decide(DecisionAction action) {
        Set<PendingAccount> selected = pendingGrid.getSelectedItems();
        if (selected.isEmpty()) {
            return;
        }
        List<AccountDecision> decisions = selected.stream()
                .map(account -> new AccountDecision(
                        account.accountId(), assignedRoles.getOrDefault(account.accountId(), account.roles())))
                .toList();
        showResults(approvalService.decide(action, decisions));
        refresh();
    }

    private void showResults(List<DecisionResult> decisionResults) {
        results.removeAll();
        results.setVisible(!decisionResults.isEmpty());
        decisionResults.forEach(result -> {
            Paragraph message =
                    new Paragraph((result.email().isBlank() ? "Account " + result.accountId() : result.email())
                            + ": "
                            + result.outcome()
                            + " - "
                            + result.message());
            message.addClassName(result.outcome().name().toLowerCase());
            results.add(message);
        });
    }

    private void retryNotification(FailedNotification notification) {
        boolean sent;
        String message;
        try {
            sent = approvalService.retryNotification(notification.accountId());
            message = sent ? "Notification email sent." : "Notification email still failed.";
        } catch (AlreadySentException exception) {
            sent = true;
            message = "Notification email was already sent.";
        } catch (IllegalArgumentException | java.util.NoSuchElementException exception) {
            showResults(List.of(DecisionResult.stale(notification.accountId())));
            refresh();
            return;
        }
        showResults(List.of(new DecisionResult(
                notification.accountId(),
                notification.email(),
                sent
                        ? AccountApprovalService.DecisionOutcome.NOTIFICATION_SENT
                        : AccountApprovalService.DecisionOutcome.NOTIFICATION_FAILED,
                message,
                sent)));
        refresh();
    }

    private void refresh() {
        List<PendingAccount> pending = approvalService.pendingAccounts(searchField.getValue());
        assignedRoles.clear();
        pendingGrid.setItems(pending);
        pendingGrid.deselectAll();
        emptyState.setVisible(pending.isEmpty());
        pendingGrid.setVisible(!pending.isEmpty());
        retryGrid.setItems(approvalService.failedNotifications());
        updateActionState();
    }

    private void updateActionState() {
        boolean enabled = !pendingGrid.getSelectedItems().isEmpty();
        approveButton.setEnabled(enabled);
        denyButton.setEnabled(enabled);
    }
}
