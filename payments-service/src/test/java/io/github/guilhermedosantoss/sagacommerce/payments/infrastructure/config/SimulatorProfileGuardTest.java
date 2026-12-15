package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider.SimulatorSettings;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** Decision D11: the simulator's fault injection can only be switched on together with the demo or test profile. */
class SimulatorProfileGuardTest {

    private static final SimulatorSettings SCENARIOS_ON = new SimulatorSettings(100_000, true, 2);
    private static final SimulatorSettings SCENARIOS_OFF = new SimulatorSettings(100_000, false, 2);

    @Test
    void scenariosWithoutDemoOrTestStopTheStartup() {
        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("prod");

        assertThatThrownBy(() -> PaymentsConfiguration.requireScenariosOnlyInDemoOrTest(SCENARIOS_ON, production))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("demo or test");
        assertThatThrownBy(() ->
                        PaymentsConfiguration.requireScenariosOnlyInDemoOrTest(SCENARIOS_ON, new MockEnvironment()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void scenariosAreAcceptedInDemoAndTestAndOffIsAlwaysAccepted() {
        for (String profile : new String[] {"demo", "test"}) {
            MockEnvironment environment = new MockEnvironment();
            environment.setActiveProfiles(profile);
            assertThatCode(() -> PaymentsConfiguration.requireScenariosOnlyInDemoOrTest(SCENARIOS_ON, environment))
                    .doesNotThrowAnyException();
        }
        assertThatCode(() ->
                        PaymentsConfiguration.requireScenariosOnlyInDemoOrTest(SCENARIOS_OFF, new MockEnvironment()))
                .doesNotThrowAnyException();
    }
}
