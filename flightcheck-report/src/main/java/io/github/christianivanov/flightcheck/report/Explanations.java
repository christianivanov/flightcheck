package io.github.christianivanov.flightcheck.report;

import java.util.List;

/**
 * What an LLM had to say about a comparison.
 *
 * @param model    name of the model, so that readers know who wrote it
 * @param accepted explanations whose every reference was found in what the model was given
 * @param rejected how many others were left out because a reference was not
 */
public record Explanations(String model, List<Explanation> accepted, int rejected) {

    public Explanations {
        accepted = List.copyOf(accepted);
    }
}
