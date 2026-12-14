package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.ProvisioningReport;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The report feeds the kafkaTopics health indicator; it must not change after it is published. */
class ProvisioningReportTest {

    @Test
    void isASnapshotThatCallersCannotChange() {
        List<String> created = new ArrayList<>(List.of("orders.created"));
        ProvisioningReport report = new ProvisioningReport(created, new ArrayList<>(), new ArrayList<>());

        created.add("orders.confirmed");

        assertThat(report.created()).containsExactly("orders.created");
        assertThatThrownBy(() -> report.drift().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }
}
