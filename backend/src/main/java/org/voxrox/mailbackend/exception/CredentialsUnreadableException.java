package org.voxrox.mailbackend.exception;

import javax.crypto.AEADBadTagException;

import org.springframework.http.HttpStatus;
import org.voxrox.mailbackend.core.security.CryptoOperationException;

/**
 * An account's stored password or refresh token cannot be decrypted. In
 * practice {@code crypto.bin} was deleted or replaced, which is also how a
 * backup is opened on another computer. Only the user can put it right, by
 * typing the password again or signing in again, so it says that.
 * <p>
 * The code is the one a rejected sign-in's account answers with: its remedy,
 * the link to Settings, Accounts, is the same.
 */
public final class CredentialsUnreadableException extends AppException {

    private static final long serialVersionUID = 1L;

    public CredentialsUnreadableException(String username, CryptoOperationException cause) {
        super(ErrorCode.MAIL_ACCOUNT_REQUIRES_REAUTH, "The stored credentials of the account cannot be decrypted.",
                HttpStatus.UNAUTHORIZED, cause, "error.mail.credentialsUnreadable", username);
    }

    /**
     * Whether the credentials were sealed with another key, or changed since: no
     * later attempt can read them. Any other failure to decrypt may pass.
     */
    public boolean isSealedWithAnotherKey() {
        Throwable failure = getCause();
        return failure != null && failure.getCause() instanceof AEADBadTagException;
    }
}
