package io.github.christianivanov.flightcheck.junit;

import io.github.christianivanov.flightcheck.api.Flightcheck;
import jdk.jfr.Category;
import jdk.jfr.DataAmount;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/** Marks one execution of a test, so that a recording of a whole suite can be split per test. */
@Name(Flightcheck.TEST_EVENT)
@Label("flightcheck Test")
@Category("flightcheck")
@Description("One execution of a test recorded by flightcheck")
@StackTrace(false)
final class TestEvent extends Event {

    @Label("Test")
    String test;

    @Label("Allocated Bytes")
    @Description("Bytes the test's thread allocated, measured exactly; negative if the JVM cannot tell")
    @DataAmount
    long allocatedBytes;
}
