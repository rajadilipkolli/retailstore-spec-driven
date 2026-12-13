# UC-007: Approve Pending Accounts

---

**As an** ADMIN, **I want to** review pending registered accounts and approve them with appropriate roles **so that** approved users can sign in securely.

**Status:** Implemented
**Date:** 2026-12-13

> A use case cannot be marked as **Implemented** unless all criteria in the `/implement-use-case` skill are fulfilled.

## Actors

- **Primary actor:** ADMIN
- **Secondary actors:** Registered user, Spring Security authentication provider, and SMTP/email delivery service

## Preconditions

- The ADMIN is authenticated and authorized to manage user accounts.
- A user successfully submitted registration, creating a `UserAccount` with a normalized, unique email.
- The pending account has a stored password hash and requested roles.
- The pending account has not yet been approved or rejected.
- In the development profile, startup has attempted to create the local administrator if one does not exist.

## Trigger

An ADMIN opens the pending-account approval page from the shared navigation.

## Main Flow

<!-- coderabbit-ai-generated:v1 -->

<!-- coderabbit-ai-generated-section:v1:5f6488332b1d829a31492033d66ae380bbe75b9b55c6a895d0dbdf8b795ef560 -->

1. The ADMIN opens `/admin/account-approvals`.
2. The system displays pending accounts with their email addresses and requested roles.
3. The ADMIN optionally searches by email or requested role.
4. The system displays the matching accounts.
5. The ADMIN selects one or more pending accounts.
6. The system enables the bulk decision actions.
7. The ADMIN reviews or changes the roles for each selected account.
8. The system displays the selected roles; the registered default is `WAREHOUSE_STAFF`.
9. The ADMIN chooses **Approve** or **Deny**.
10. The system completes the batch and displays each account's result in the updated view.

As part of step 10, the system validates and processes each selected account independently.
Approval requires at least one role, onboards the account with the selected roles, and retains the registered password hash.
Denial persists the account as rejected for audit and prevents authentication.
The system sends a decision email without including a password or password hash and refreshes the pending list.

## Alternative Flows

### No matching accounts

- **Branches from:** Main Flow step 3
- **Condition:** No pending accounts match the search or no pending accounts remain.
- **Flow:** The system shows an empty-state message and restores a clear-all-search action.
- **Outcome:** The use case remains on the approval page; no account state changes.

### No accounts selected

- **Branches from:** Main Flow step 5
- **Condition:** The ADMIN has not selected at least one account.
- **Flow:** The system keeps bulk actions disabled and explains that a selection is required.
- **Outcome:** No account state changes.

### Approval has no role

- **Branches from:** Main Flow step 10
- **Condition:** An account selected for approval has no role.
- **Flow:** The system rejects that account's approval with a role validation error while continuing independent processing of other valid selections.
- **Outcome:** The invalid account remains pending.

### Account status changed concurrently

- **Branches from:** Main Flow step 10
- **Condition:** Another ADMIN approved or rejected a selected account before the current decision commits.
- **Flow:** The system skips the stale account, preserves the earlier decision, refreshes the list, and reports that its status changed.
- **Outcome:** The stale account is not overwritten; other valid selections may complete.

### Decision email delivery fails

- **Branches from:** Main Flow step 10
- **Condition:** The SMTP service cannot deliver the approval or rejection email.
- **Flow:** The system keeps the committed account decision, displays a warning, records that notification delivery failed, and makes an email retry action available.
- **Outcome:** Approval or rejection remains effective; the ADMIN may retry notification delivery later.

### Unauthorized access

- **Branches from:** Main Flow step 1
- **Condition:** The current user lacks the `ADMIN` role.
- **Flow:** Spring Security denies the route and the system processes no account decision.
- **Outcome:** No account state changes.

### Rejected account submitted again

- **Branches from:** Main Flow step 10
- **Condition:** The selected account is already rejected.
- **Flow:** The system treats the item as stale and reports that it is rejected rather than silently approving it.
- **Outcome:** The rejected account remains auditable and cannot authenticate until a separate explicit recovery policy is added.

<!-- /coderabbit-ai-generated:v1 -->

## Postconditions

### Success

- Each approved account is onboarded with at least one selected role.
- Approved users can authenticate with their registered password and receive their approved roles.
- Each rejected account remains stored as rejected and cannot authenticate.
- The pending list is refreshed and displays the outcome for each selected account.
- An approval or rejection email is sent or queued for every successfully decided account.

### Failure

- Unauthorized and unselected actions make no account changes.
- Invalid role selections leave the affected account pending.
- Concurrently changed items retain the earlier decision and are not overwritten.
- Email delivery failure does not roll back a committed approval or rejection.

## Business Rules

| ID | Rule |
|----|------|
| BR-01 | Only users with the `ADMIN` role may view the approval page or submit decisions. |
| BR-02 | Only pending accounts can be approved or rejected. |
| BR-03 | An approved account must have at least one role. |
| BR-04 | `USER`, `ADMIN`, `INVENTORY_MANAGER`, `WAREHOUSE_STAFF`, and `PURCHASING_MANAGER` are valid assignable roles. |
| BR-05 | `WAREHOUSE_STAFF` is the default role attached during registration unless the ADMIN changes it during approval. |
| BR-06 | Approval retains the password hash supplied during registration; it does not reset or regenerate the password. |
| BR-07 | Rejected accounts remain persisted for audit purposes and cannot authenticate. |
| BR-08 | A rejected account cannot be silently re-approved in this workflow. |
| BR-09 | Bulk approval and denial process selected pending accounts independently. |
| BR-10 | Search matches the pending account email and requested roles. |
| BR-11 | Approval and rejection emails contain no password or password hash and provide only decision and sign-in guidance. |
| BR-12 | A failed notification does not change a successfully committed account decision. |
| BR-13 | On development startup, create `admin@retailstore.com` with the `ADMIN` role when the account does not already exist. |
| BR-14 | The development administrator password is required from `APP_ADMIN_PASSWORD`; startup does not replace the password or roles of an existing account. |

## Acceptance Criteria

- An ADMIN can view only pending accounts on the approval page.
- An ADMIN can search pending accounts by email or requested role.
- An ADMIN can select one or multiple accounts and assign valid roles.
- Approving an account onboards it without changing its registered password.
- Denying an account persists a rejected state and leaves it unable to authenticate.
- Bulk actions expose independent success, validation, conflict, and email-delivery outcomes.
- A stale concurrent decision is not overwritten.
- A non-ADMIN cannot access the page or invoke approval operations.
- Approval and rejection send the appropriate email; failed delivery retains the account decision and offers retry.
- Empty search results and no-selection states are clear and non-destructive.
- The UI is responsive and usable on desktop, tablet, and mobile.

## Tests

> Write UI tests that verify the acceptance criteria above. See `architecture.md` § Testing for conventions.

- [x] `UC007ApprovePendingAccountsTest`
- [x] Verify ADMIN-only routing and service authorization.
- [x] Verify the main flow for single-account approval with default and changed roles.
- [x] Verify single-account and bulk rejection retain rejected audit state.
- [x] Verify role validation, retained credentials, and authentication after approval.
- [x] Verify search, empty results, and disabled no-selection actions.
- [x] Verify stale account handling and independent bulk processing.
- [x] Verify approval/rejection email content, delivery failure, and retry.
- [x] Verify all business rules BR-01 through BR-14.
- [x] Verify development startup creates the administrator only when absent and requires `APP_ADMIN_PASSWORD`.
- [x] Verify later development startups preserve the existing administrator's password and roles.
- [x] Verify navigation, layout, contrast, and responsive behavior.

## Visual Verification

<!-- coderabbit-ai-generated:v1 -->

<!-- coderabbit-ai-generated-section:v1:fb08048a24dfebffc58c7bd3b17b1bd0d3fe811ce50f284c1b13f61d41453968 -->

- Approval route, pending list, search, multi-select, role editor, actions, result, and notification retry area verified at 1920×1080.
- Approval completed from the browser with result feedback and pending-list refresh.
- Desktop, tablet, and mobile layouts have no page-level horizontal overflow; the shared navigation becomes full-width when stacked.

<!-- /coderabbit-ai-generated:v1 -->

## Navigation

Authenticated ADMIN users reach the approval workflow through the shared navigation panel on `/home`. A **Pending Accounts** link is visible only to users with the `ADMIN` role.

## UI / Routes

Use a Vaadin Flow ADMIN view. The page contains a responsive account list or table with:

- Email and requested-role search controls
- Multi-selection checkboxes
- A role multi-select editor supporting the valid assignable roles
- **Approve** and **Deny** bulk actions
- Per-account result and email-delivery status
- A retry action for failed decision-email delivery
- Clear empty, validation, conflict, and success feedback

| Route | Access | Notes |
|-------|--------|-------|
| `/admin/account-approvals` | ADMIN | Review, approve, and reject pending registered accounts; `@RolesAllowed("ADMIN")` |
