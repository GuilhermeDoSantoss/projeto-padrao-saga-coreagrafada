package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.ProvisioningReport;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner.TopicProvisioningException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.CreateTopicsResult;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.ListTopicsResult;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.errors.ClusterAuthorizationException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The controller confirms a creation before the broker that answers the next request has applied it,
 * so a topic created a moment ago can still be unknown. A real broker shows this only now and then;
 * here the answers are scripted.
 */
class TopicProvisionerTest {

    private static final String TOPIC = "orders.created";
    private static final TopicSpec SPEC = new TopicSpec(TOPIC, 1, (short) 1, Duration.ofDays(7), 1);

    private final Admin admin = mock(Admin.class);

    @BeforeEach
    void theTopicIsCreatedByThisRun() {
        ListTopicsResult topics = mock(ListTopicsResult.class);
        when(topics.names()).thenReturn(KafkaFuture.completedFuture(Set.of()));
        when(admin.listTopics()).thenReturn(topics);
        CreateTopicsResult creation = mock(CreateTopicsResult.class);
        when(creation.values()).thenReturn(Map.of(TOPIC, KafkaFuture.completedFuture(null)));
        when(admin.createTopics(anyCollection())).thenReturn(creation);
    }

    @Test
    void waitsForATopicThatTheBrokerDoesNotKnowYet() {
        DescribeTopicsResult unknown = failed(new UnknownTopicOrPartitionException());
        DescribeTopicsResult known = described();
        when(admin.describeTopics(anyCollection())).thenReturn(unknown, unknown, known);

        ProvisioningReport report = new TopicProvisioner(admin, Duration.ofSeconds(10)).provision(List.of(SPEC));

        assertThat(report.created()).containsExactly(TOPIC);
        assertThat(report.drift()).isEmpty();
        verify(admin, times(3)).describeTopics(anyCollection());
        verify(admin, times(1)).createTopics(anyCollection());
    }

    @Test
    void givesUpWithinTheTimeoutWhenTheTopicStaysUnknown() {
        DescribeTopicsResult unknown = failed(new UnknownTopicOrPartitionException());
        when(admin.describeTopics(anyCollection())).thenReturn(unknown);
        var provisioner = new TopicProvisioner(admin, Duration.ofMillis(300));

        long start = System.nanoTime();
        assertThatThrownBy(() -> provisioner.provision(List.of(SPEC)))
                .isInstanceOf(TopicProvisioningException.class)
                .hasCauseInstanceOf(UnknownTopicOrPartitionException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        verify(admin, atLeast(2)).describeTopics(anyCollection());
    }

    @Test
    void reportsAnyOtherErrorAtOnce() {
        DescribeTopicsResult denied = failed(new ClusterAuthorizationException("denied"));
        when(admin.describeTopics(anyCollection())).thenReturn(denied);
        var provisioner = new TopicProvisioner(admin, Duration.ofSeconds(10));

        assertThatThrownBy(() -> provisioner.provision(List.of(SPEC)))
                .isInstanceOf(TopicProvisioningException.class)
                .hasCauseInstanceOf(ClusterAuthorizationException.class);

        verify(admin, times(1)).describeTopics(anyCollection());
    }

    private static DescribeTopicsResult described() {
        var node = new Node(1, "localhost", 9092);
        var partition = new TopicPartitionInfo(0, node, List.of(node), List.of(node));
        return answer(
                KafkaFuture.completedFuture(Map.of(TOPIC, new TopicDescription(TOPIC, false, List.of(partition)))));
    }

    private static DescribeTopicsResult failed(RuntimeException error) {
        var future = new KafkaFutureImpl<Map<String, TopicDescription>>();
        future.completeExceptionally(error);
        return answer(future);
    }

    private static DescribeTopicsResult answer(KafkaFuture<Map<String, TopicDescription>> future) {
        DescribeTopicsResult result = mock(DescribeTopicsResult.class);
        when(result.allTopicNames()).thenReturn(future);
        return result;
    }
}
