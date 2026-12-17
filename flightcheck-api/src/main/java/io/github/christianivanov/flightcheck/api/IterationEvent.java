package io.github.christianivanov.flightcheck.api;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Marks one measured iteration of a scenario. flightcheck divides every metric by the number of
 * these events, so results stay comparable when the amount of work changes.
 */
@Name(Flightcheck.ITERATION_EVENT)
@Label("flightcheck Iteration")
@Category("flightcheck")
@Description("One measured iteration of a flightcheck scenario")
@StackTrace(false)
final class IterationEvent extends Event {

    @Label("Scenario")
    String scenario;
}
