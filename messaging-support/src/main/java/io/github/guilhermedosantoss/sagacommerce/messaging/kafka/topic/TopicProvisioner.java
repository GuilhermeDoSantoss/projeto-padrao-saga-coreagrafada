package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.CreateTopicsResult;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;

/**
 * Creates missing owned topics and reports drift on existing ones.
 *
 * <p>Existing topics are <strong>never modified</strong>: increasing partitions would change the
 * key-to-partition mapping and break per-order ordering, so drift is only reported.
 */
public final class TopicProvisioner {

    private static final Duration UNKNOWN_TOPIC_PAUSE = Duration.ofMillis(100);

    private final Admin admin;
    private final Duration timeout;

    public TopicProvisioner(Admin admin, Duration timeout) {
        this.admin = Objects.requireNonNull(admin, "admin");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    /**
     * Ensures every topic exists.
     *
     * @throws TopicProvisioningException if the broker cannot be reached or rejects the request
     */
    public ProvisioningReport provision(List<TopicSpec> specs) {
        if (specs.isEmpty()) {
            return new ProvisioningReport(List.of(), List.of(), List.of());
        }
        Set<String> existing = await(admin.listTopics().names(), "list topics");

        List<String> created = new ArrayList<>();
        List<String> alreadyPresent = new ArrayList<>();
        List<TopicSpec> missing = new ArrayList<>();
        for (TopicSpec spec : specs) {
            if (existing.contains(spec.name())) {
                alreadyPresent.add(spec.name());
            } else {
                missing.add(spec);
            }
        }
        if (!missing.isEmpty()) {
            CreateTopicsResult result = admin.createTopics(
                    missing.stream().map(TopicSpec::toNewTopic).toList());
            for (TopicSpec spec : missing) {
                if (createOrDetectRace(result.values().get(spec.name()), spec.name())) {
                    created.add(spec.name());
                } else {
                    alreadyPresent.add(spec.name());
                }
            }
        }
        return new ProvisioningReport(created, alreadyPresent, detectDrift(specs));
    }

    private boolean createOrDetectRace(KafkaFuture<Void> creation, String topic) {
        try {
            creation.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof TopicExistsException) {
                return false; // created concurrently by another instance
            }
            throw new TopicProvisioningException("could not create topic " + topic, ex.getCause());
        } catch (TimeoutException ex) {
            throw new TopicProvisioningException("timed out creating topic " + topic, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TopicProvisioningException("interrupted while creating topic " + topic, ex);
        }
    }

    private List<String> detectDrift(List<TopicSpec> specs) {
        Map<String, TopicDescription> descriptions =
                describe(specs.stream().map(TopicSpec::name).toList());
        List<String> drift = new ArrayList<>();
        for (TopicSpec spec : specs) {
            TopicDescription description = descriptions.get(spec.name());
            int partitions = description.partitions().size();
            int replicas = description.partitions().getFirst().replicas().size();
            if (partitions != spec.partitions() || replicas != spec.replicationFactor()) {
                drift.add("%s: expected %d partitions / RF %d, found %d / %d"
                        .formatted(spec.name(), spec.partitions(), spec.replicationFactor(), partitions, replicas));
            }
        }
        return List.copyOf(drift);
    }

    /**
     * The controller confirms a creation before the broker that answers this request has applied it, so
     * a topic that exists can still be unknown for a moment. Only that answer is asked again, and only
     * until the timeout.
     */
    private Map<String, TopicDescription> describe(List<String> topics) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            try {
                return await(admin.describeTopics(topics).allTopicNames(), "describe topics");
            } catch (TopicProvisioningException ex) {
                boolean unknownYet = ex.getCause() instanceof UnknownTopicOrPartitionException;
                if (!unknownYet || System.nanoTime() - deadline >= 0) {
                    throw ex;
                }
            }
            pause();
        }
    }

    private static void pause() {
        try {
            Thread.sleep(UNKNOWN_TOPIC_PAUSE);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TopicProvisioningException("interrupted while waiting for a new topic", ex);
        }
    }

    private <T> T await(KafkaFuture<T> future, String operation) {
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (ExecutionException ex) {
            throw new TopicProvisioningException(operation + " failed", ex.getCause());
        } catch (TimeoutException ex) {
            throw new TopicProvisioningException(operation + " timed out after " + timeout, ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new TopicProvisioningException(operation + " interrupted", ex);
        }
    }

    /**
     * Outcome of one successful provisioning run.
     *
     * @param created topics created by this run
     * @param alreadyPresent topics that already existed
     * @param drift human-readable differences between desired and actual configuration
     */
    public record ProvisioningReport(List<String> created, List<String> alreadyPresent, List<String> drift) {

        public ProvisioningReport {
            created = List.copyOf(created);
            alreadyPresent = List.copyOf(alreadyPresent);
            drift = List.copyOf(drift);
        }
    }

    /** The broker could not be reached or rejected the request; provisioning should be retried. */
    public static final class TopicProvisioningException extends RuntimeException {
        public TopicProvisioningException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
