package com.example.retailstore.security;

public interface EmailSender {

    /**
     * Sends a password-reset link to an account holder.
     *
     * @param recipient destination email address
     * @param resetUrl single-use password-reset URL
     */
    void sendPasswordReset(String recipient, String resetUrl);

    /** Sends a successful account-approval notification. */
    default void sendAccountApproved(String recipient) {
        throw new UnsupportedOperationException("Account approval email is not configured.");
    }

    /** Sends a rejected account registration notification. */
    default void sendAccountRejected(String recipient) {
        throw new UnsupportedOperationException("Account rejection email is not configured.");
    }
}
