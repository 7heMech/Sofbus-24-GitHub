package bg.znestorov.sofbus24.automation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

public class AutomationPluginTest {

    private static Arrival arrival(int minutes) {
        return new Arrival("0012", "Stop", "76", "bus", "Direction", minutes, "10:0" + minutes, 0,
                "In " + minutes);
    }

    @Test
    public void returnsArraysAndText() {
        Map<String, String> variables = AutomationPlugin.createVariables(new ApiResult<>(ApiStatus.OK,
                "", Arrays.asList(arrival(1), arrival(2), arrival(3), arrival(4))));

        assertEquals("ok", variables.get("%status"));
        assertEquals("4", variables.get("%count"));
        assertEquals("In 1\nIn 2\nIn 3", variables.get("%text"));
        assertEquals("1", variables.get("%minutes1"));
        assertEquals("4", variables.get("%minutes4"));
        assertEquals("10:04", variables.get("%time4"));
        assertEquals("76", variables.get("%line1"));
        assertEquals("0012", variables.get("%stop1"));
        assertFalse(variables.containsKey("%errmsg"));
    }

    @Test
    public void nothingComingIsNotAnError() {
        Map<String, String> variables = AutomationPlugin.createVariables(new ApiResult<>(
                ApiStatus.NO_ARRIVALS, "Nothing", Collections.<Arrival>emptyList()));

        assertEquals("no_arrivals", variables.get("%status"));
        assertEquals("0", variables.get("%count"));
        assertEquals("Nothing", variables.get("%text"));
        assertFalse(variables.containsKey("%errmsg"));
    }

    @Test
    public void returnsErrors() {
        Map<String, String> variables = AutomationPlugin.createVariables(new ApiResult<>(
                ApiStatus.ACCESS_DISABLED, "Turn it on", Collections.<Arrival>emptyList()));

        assertEquals("access_disabled", variables.get("%status"));
        assertEquals("Turn it on", variables.get("%errmsg"));
        assertFalse(variables.containsKey("%text"));
    }

}
