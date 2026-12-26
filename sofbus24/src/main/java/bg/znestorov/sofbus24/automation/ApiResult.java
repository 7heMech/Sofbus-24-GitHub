package bg.znestorov.sofbus24.automation;

import java.util.Collections;
import java.util.List;

/**
 * The result of an automation query
 *
 * @param <T> the type of the rows - {@link Arrival}, {@link Stop} and so on
 */
public class ApiResult<T> {

    private final ApiStatus status;
    private final String message;
    private final List<T> rows;

    ApiResult(ApiStatus status, String message, List<T> rows) {
        this.status = status;
        this.message = message;
        this.rows = Collections.unmodifiableList(rows);
    }

    public ApiStatus getStatus() {
        return status;
    }

    /**
     * Get a message for the user in the application language. It is never null, but it is
     * empty if there is nothing to be said.
     */
    public String getMessage() {
        return message;
    }

    /**
     * Get the found rows. They are available only if the status is {@link ApiStatus#OK}.
     */
    public List<T> getRows() {
        return rows;
    }

}
