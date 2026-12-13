package com.example.retailstore.performance;

import com.example.retailstore.security.EmailSender;
import com.example.retailstore.security.SmtpEmailSender;
import java.util.Map;
import java.util.function.Supplier;

/** Records SMTP acceptance for the reset request on the current runner thread. */
final class PerformanceMailAudit implements EmailSender {

    private final SmtpEmailSender delegate;
    private final ThreadLocal<Boolean> accepted = new ThreadLocal<>();

    PerformanceMailAudit(SmtpEmailSender delegate) {
        this.delegate = delegate;
    }

    Map<String, Object> auditPasswordReset(Supplier<String> request) {
        accepted.set(false);
        try {
            String message = request.get();
            return Map.of("message", message, "mailAccepted", Boolean.TRUE.equals(accepted.get()));
        } finally {
            accepted.remove();
        }
    }

    @Override
    public void sendPasswordReset(String recipient, String resetUrl) {
        delegate.sendPasswordReset(recipient, resetUrl);
        if (Boolean.FALSE.equals(accepted.get())) {
            accepted.set(true);
        }
    }

    @Override
    public void sendAccountApproved(String recipient) {
        delegate.sendAccountApproved(recipient);
    }

    @Override
    public void sendAccountRejected(String recipient) {
        delegate.sendAccountRejected(recipient);
    }
}
