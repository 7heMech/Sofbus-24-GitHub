package bg.znestorov.sofbus24.automation;

import java.util.Locale;

/**
 * The outcome of an automation query. The codes are part of the public API, so they
 * shouldn't be changed.
 */
public enum ApiStatus {

    /**
     * There is at least one result
     */
    OK,

    /**
     * Everything is fine, but there is nothing expected at the moment
     */
    NO_ARRIVALS,

    /**
     * There is no such stop
     */
    STOP_NOT_FOUND,

    /**
     * The user hasn't saved any stops in Favourites
     */
    NO_SAVED_STOPS,

    /**
     * The information can't be retrieved
     */
    NETWORK_ERROR,

    /**
     * The user hasn't allowed the access to the saved stops
     */
    ACCESS_DISABLED,

    /**
     * The query is not valid
     */
    BAD_REQUEST;

    public String getCode() {
        return name().toLowerCase(Locale.ENGLISH);
    }

    /**
     * Check if the query is answered ("nothing is coming" is an answer too)
     */
    public boolean isAnswer() {
        return this == OK || this == NO_ARRIVALS;
    }

}
