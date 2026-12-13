package com.example.retailstore.security;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserAccountRepository extends JpaRepository<UserAccount, Long> {

    /**
     * Finds an account by its normalized email address.
     *
     * @param email normalized account email address
     * @return the matching account, when present
     */
    Optional<UserAccount> findByEmail(String email);

    /** Accounts awaiting an administrative decision. */
    List<UserAccount> findAllByApprovalStatusOrderByCreatedAtDesc(AccountStatus approvalStatus);

    /** Decided accounts whose notification needs retrying. */
    List<UserAccount> findAllByNotificationStatusOrderByUpdatedAtDesc(NotificationStatus notificationStatus);
}
