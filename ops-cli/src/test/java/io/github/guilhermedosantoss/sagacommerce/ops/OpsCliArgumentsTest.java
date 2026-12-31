package io.github.guilhermedosantoss.sagacommerce.ops;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Review finding F6: arguments a command does not consume are refused before connecting to the cluster. */
class OpsCliArgumentsTest {

    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final OpsCli cli = new OpsCli(new PrintStream(output, true, StandardCharsets.UTF_8));

    @Test
    void aMisspeltRecordOptionIsRefusedInsteadOfReplayingTheWholeTopic() {
        int exit = cli.run(new String[] {
            "--bootstrap",
            "unreachable:1",
            "replay",
            "orders.created.inventory-service.dlt",
            "--recrod",
            "orders.created.inventory-service.dlt:0:5",
            "--operator",
            "ana",
            "--reason",
            "db back",
            "--skip-ready-check"
        });

        assertThat(exit).as("usage error, nothing published").isEqualTo(1);
        assertThat(output.toString(StandardCharsets.UTF_8))
                .contains("unexpected argument(s)")
                .contains("--recrod");
    }

    @Test
    void aMisspeltFlagIsRefused() {
        assertThat(OpsCli.unexpectedArguments(
                        "replay", List.of("dlt", "--operator", "a", "--reason", "b", "--dryrun", "--skip-ready-check")))
                .contains("--dryrun");
    }

    /** {@code --reason $REASON --dry-run} with REASON empty: the flag must not become the reason of a real replay. */
    @Test
    void anOptionIsNeverTakenAsTheValueOfAnotherOption() {
        int exit = cli.run(new String[] {
            "--bootstrap",
            "unreachable:1",
            "replay",
            "orders.created.inventory-service.dlt",
            "--operator",
            "ana",
            "--ready-url",
            "http://localhost:1/ready",
            "--reason",
            "--dry-run"
        });

        assertThat(exit).as("usage error, nothing published").isEqualTo(1);
        assertThat(output.toString(StandardCharsets.UTF_8)).contains("--reason needs a value");
    }

    @Test
    void extraPositionalArgumentsAreRefused() {
        assertThat(OpsCli.unexpectedArguments("list", List.of("dlt-a", "dlt-b")))
                .contains("dlt-b");
        assertThat(OpsCli.unexpectedArguments("audit", List.of("dlt-a"))).isNotNull();
    }

    @Test
    void theDocumentedFormsAreAccepted() {
        assertThat(OpsCli.unexpectedArguments(
                        "replay",
                        List.of(
                                "dlt",
                                "--operator",
                                "a",
                                "--reason",
                                "b",
                                "--ready-url",
                                "http://x/ready",
                                "--record",
                                "dlt:0:1",
                                "--record",
                                "dlt:0:2",
                                "--dry-run")))
                .isNull();
        assertThat(OpsCli.unexpectedArguments(
                        "replay", List.of("dlt", "--operator", "a", "--reason", "b", "--skip-ready-check")))
                .isNull();
        assertThat(OpsCli.unexpectedArguments("resolve", List.of("dlt", "--operator", "a", "--reason", "b")))
                .isNull();
        assertThat(OpsCli.unexpectedArguments("list", List.of("dlt"))).isNull();
        assertThat(OpsCli.unexpectedArguments("status", List.of("dlt"))).isNull();
        assertThat(OpsCli.unexpectedArguments("inventory", List.of())).isNull();
        assertThat(OpsCli.unexpectedArguments("audit", List.of())).isNull();
    }
}
