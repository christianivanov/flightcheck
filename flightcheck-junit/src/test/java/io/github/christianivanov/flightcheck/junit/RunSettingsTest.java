package io.github.christianivanov.flightcheck.junit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionConfigurationException;

class RunSettingsTest {

    @Test
    void environmentVariablesWinOverConfigurationParameters() {
        var env = Map.of("FLIGHTCHECK_LABEL", "head", "FLIGHTCHECK_RUN", "4", "FLIGHTCHECK_OUTPUT_DIR", "/tmp/fc");
        var params = Map.of("flightcheck.label", "base", "flightcheck.run", "1");

        var settings = RunSettings.resolve(env::get, key -> Optional.ofNullable(params.get(key)));

        assertThat(settings).isEqualTo(new RunSettings("head", 4, Path.of("/tmp/fc")));
        assertThat(settings.recordingFile("Checkout.pay")).isEqualTo(Path.of("/tmp/fc/head/Checkout.pay/run-4.jfr"));
    }

    @Test
    void runDefaultsToOne() {
        var settings = RunSettings.resolve(Map.of("FLIGHTCHECK_LABEL", "base")::get, key -> Optional.empty());

        assertThat(settings.run()).isEqualTo(1);
    }

    @Test
    void rejectsBadValues() {
        assertThatThrownBy(
                        () -> RunSettings.resolve(Map.of("FLIGHTCHECK_LABEL", "../etc")::get, key -> Optional.empty()))
                .isInstanceOf(ExtensionConfigurationException.class)
                .hasMessageContaining("simple name");
        assertThatThrownBy(() -> RunSettings.resolve(
                        Map.of("FLIGHTCHECK_LABEL", "base", "FLIGHTCHECK_RUN", "0")::get, key -> Optional.empty()))
                .isInstanceOf(ExtensionConfigurationException.class)
                .hasMessageContaining("positive");
    }
}
