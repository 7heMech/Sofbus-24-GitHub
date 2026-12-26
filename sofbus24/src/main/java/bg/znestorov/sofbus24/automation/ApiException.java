package bg.znestorov.sofbus24.automation;

import androidx.annotation.StringRes;

/**
 * An expected failure of an automation query, which is shown to the user
 */
class ApiException extends Exception {

    private final ApiStatus status;
    private final int messageId;
    private final Object[] messageArgs;

    ApiException(ApiStatus status, @StringRes int messageId, Object... messageArgs) {
        super(status.getCode());
        this.status = status;
        this.messageId = messageId;
        this.messageArgs = messageArgs;
    }

    ApiStatus getStatus() {
        return status;
    }

    @StringRes
    int getMessageId() {
        return messageId;
    }

    Object[] getMessageArgs() {
        return messageArgs;
    }

}
