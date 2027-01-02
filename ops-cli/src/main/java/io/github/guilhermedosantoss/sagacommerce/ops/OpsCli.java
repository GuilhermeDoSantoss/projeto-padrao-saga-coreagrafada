package io.github.guilhermedosantoss.sagacommerce.ops;

import java.io.PrintStream;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Operator command line for the dead-letter topics (ADR-017, runbook {@code docs/operations/dlt-runbook.md}).
 *
 * <pre>
 * ops-cli [--bootstrap host:port] inventory
 * ops-cli [--bootstrap host:port] list   &lt;dlt-topic&gt;
 * ops-cli [--bootstrap host:port] replay &lt;dlt-topic&gt; --operator NAME --reason TEXT
 *                                        (--ready-url URL | --skip-ready-check)
 *                                        [--record dlt:partition:offset]... [--dry-run]
 * ops-cli [--bootstrap host:port] resolve &lt;dlt-topic&gt; --operator NAME --reason TEXT
 * ops-cli [--bootstrap host:port] status &lt;dlt-topic&gt;
 * ops-cli [--bootstrap host:port] audit
 * </pre>
 *
 * Exit codes: 0 success, 1 usage error, 2 operational error, 3 at least one replay failed.
 */
public final class OpsCli {

    static final int MAX_REPLAYS = 3;

    private final PrintStream out;

    OpsCli(PrintStream out) {
        this.out = out;
    }

    public static void main(String[] args) {
        System.exit(new OpsCli(System.out).run(args));
    }

    int run(String[] arguments) {
        List<String> args = new ArrayList<>(List.of(arguments));
        String bootstrap;
        try {
            bootstrap = option(args, "--bootstrap")
                    .orElse(Optional.ofNullable(System.getenv("KAFKA_BOOTSTRAP_SERVERS"))
                            .orElse("localhost:9092"));
        } catch (IllegalArgumentException ex) {
            return usage(ex.getMessage());
        }
        if (args.isEmpty()) {
            return usage("missing command");
        }
        String command = args.removeFirst();
        if (!List.of("inventory", "list", "replay", "resolve", "status", "audit")
                .contains(command)) {
            return usage("unknown command " + command); // before connecting to the cluster
        }
        String problem;
        try {
            problem = unexpectedArguments(command, args);
        } catch (IllegalArgumentException ex) {
            problem = ex.getMessage(); // an option without its value
        }
        if (problem != null) {
            return usage(problem); // also before connecting: a typo must never widen a replay
        }
        try (var replayer = new DltReplayer(bootstrap, new ReplayPolicy(MAX_REPLAYS), Clock.systemUTC())) {
            return switch (command) {
                case "inventory" -> inventory(replayer);
                case "list" ->
                    args.isEmpty() ? usage("list needs a dead-letter topic") : list(replayer, args.getFirst());
                case "replay" -> replay(replayer, args);
                case "status" ->
                    args.isEmpty() ? usage("status needs a dead-letter topic") : status(replayer, args.getFirst());
                case "resolve" -> resolve(replayer, args);
                case "audit" -> audit(replayer);
                default -> usage("unknown command " + command);
            };
        } catch (IllegalArgumentException ex) {
            return usage(ex.getMessage());
        } catch (RuntimeException ex) {
            out.println("ERROR " + ex.getMessage());
            return 2;
        }
    }

    private int inventory(DltReplayer replayer) {
        Map<String, Long> counts = replayer.inventory();
        out.printf("%-55s %s%n", "DEAD-LETTER TOPIC", "RETAINED RECORDS");
        counts.forEach((topic, count) -> out.printf("%-55s %d%n", topic, count));
        return 0;
    }

    private int list(DltReplayer replayer, String dlt) {
        List<ReplayDecision> plan = replayer.plan(dlt);
        out.println(plan.size() + " record(s) in " + dlt);
        for (ReplayDecision decision : plan) {
            DltRecord r = decision.record();
            out.println("- " + r.coordinates() + "  key=" + r.key());
            out.println("    event      " + r.eventType().orElse("?") + " "
                    + r.eventId().orElse("?") + " (correlation "
                    + r.correlationId().orElse("?") + ")");
            out.println("    origin     " + r.originalTopic().orElse("?") + ":"
                    + r.originalPartition().map(String::valueOf).orElse("?") + ":"
                    + r.originalOffset().map(String::valueOf).orElse("?") + "  group "
                    + r.consumerGroup().orElse("?") + "  parked at " + r.timestamp());
            out.println("    failure    " + r.errorCategory().orElse("?") + " "
                    + r.exceptionClass().orElse("?") + ": "
                    + truncate(r.exceptionMessage().orElse(""), 160));
            out.println("    replays    " + r.replayCount());
            out.println("    decision   " + decision.verdict() + " - " + decision.reason());
        }
        return 0;
    }

    private int replay(DltReplayer replayer, List<String> args) {
        List<String> records = new ArrayList<>();
        Optional<String> record;
        while ((record = option(args, "--record")).isPresent()) {
            records.add(record.get());
        }
        String operator = option(args, "--operator").orElse(null);
        String reason = option(args, "--reason").orElse(null);
        Optional<String> readyUrl = option(args, "--ready-url");
        boolean skipReadyCheck = args.remove("--skip-ready-check");
        boolean dryRun = args.remove("--dry-run");
        if (args.isEmpty()) {
            return usage("replay needs a dead-letter topic");
        }
        if (readyUrl.isPresent() && skipReadyCheck) {
            return usage("use either --ready-url or --skip-ready-check, not both");
        }
        // ADR-017: republishing into a service that is still down only parks the event again, so leaving the
        // readiness gate out has to be a decision, not an omission
        if (readyUrl.isEmpty() && !skipReadyCheck && !dryRun) {
            return usage("replay needs --ready-url URL (the consuming service's readiness), or --skip-ready-check to"
                    + " replay without it");
        }
        if (skipReadyCheck && !dryRun) {
            out.println("WARNING readiness gate skipped: the consuming service is not checked before publishing");
        }
        List<ReplayResult> results = replayer.replay(
                args.getFirst(),
                records,
                operator,
                reason,
                dryRun,
                readyUrl.map(ReadinessCheck::http).orElse(ReadinessCheck.none()));
        results.forEach(
                r -> out.println(r.outcome() + " " + r.dltRecord() + " event " + r.eventId() + " - " + r.detail()));
        long replayed = results.stream()
                .filter(r -> r.outcome() == ReplayResult.Outcome.REPLAYED)
                .count();
        long failed = results.stream()
                .filter(r -> r.outcome() == ReplayResult.Outcome.FAILED)
                .count();
        long inDoubt = results.stream()
                .filter(r -> r.outcome() == ReplayResult.Outcome.IN_DOUBT)
                .count();
        out.println((dryRun ? "dry run: nothing published. " : "") + replayed + " replayed, " + failed + " failed, "
                + inDoubt + " in doubt, " + (results.size() - replayed - failed - inDoubt) + " not replayed");
        if (inDoubt > 0) {
            out.println("in doubt: the publication may have happened; settle with: ops-cli resolve <dlt> ...");
        }
        return failed + inDoubt > 0 ? 3 : 0;
    }

    private int resolve(DltReplayer replayer, List<String> args) {
        String operator = option(args, "--operator").orElse(null);
        String reason = option(args, "--reason").orElse(null);
        if (args.isEmpty()) {
            return usage("resolve needs a dead-letter topic");
        }
        List<ReplayStatus> resolved = replayer.resolveInDoubt(args.getFirst(), operator, reason);
        resolved.forEach(s -> out.println(s.audit().action() + " " + s.audit().dltRecord() + " event "
                + s.audit().eventId() + " - " + s.detail()));
        out.println(resolved.size() + " replay(s) in doubt settled");
        return 0;
    }

    private int status(DltReplayer replayer, String dlt) {
        List<ReplayStatus> statuses = replayer.status(dlt);
        out.println(statuses.size() + " audited replay(s) of " + dlt);
        statuses.forEach(s -> out.println(s.state() + " " + s.audit().dltRecord() + " event "
                + s.audit().eventId() + " -> " + s.audit().replayedTo() + " (" + s.detail() + ")"));
        return 0;
    }

    private int audit(DltReplayer replayer) {
        replayer.auditTrail()
                .forEach(e -> out.println(e.at() + " " + e.action() + " " + e.dltRecord() + " event " + e.eventId()
                        + " by " + e.operator() + " (" + e.reason() + ")"
                        + (e.replayedTo() == null ? "" : " -> " + e.replayedTo())
                        + (e.detail() == null ? "" : " " + e.detail())));
        return 0;
    }

    /**
     * Rejects anything a command would not consume. Without this check, a misspelt option was left over and ignored:
     * {@code replay dlt --recrod dlt:0:5 ...} replayed every eligible record instead of one (review finding F6).
     *
     * @return the problem, or {@code null} if the arguments are exactly what the command takes
     */
    static String unexpectedArguments(String command, List<String> args) {
        List<String> rest = new ArrayList<>(args);
        List<String> valued =
                switch (command) {
                    case "replay" -> List.of("--record", "--operator", "--reason", "--ready-url");
                    case "resolve" -> List.of("--operator", "--reason");
                    default -> List.of();
                };
        for (String name : valued) {
            while (option(rest, name).isPresent()) {
                // consumed; --record may repeat
            }
        }
        if (command.equals("replay")) {
            rest.remove("--skip-ready-check");
            rest.remove("--dry-run");
        }
        int positional = List.of("inventory", "audit").contains(command) ? 0 : 1;
        if (rest.size() > positional || rest.stream().anyMatch(arg -> arg.startsWith("--"))) {
            return command + ": unexpected argument(s) in " + rest + " (check the spelling of the options)";
        }
        return null;
    }

    /**
     * Removes {@code name value} from the arguments and returns the value.
     *
     * @throws IllegalArgumentException if there is no value, or if it is another option: with an empty shell variable,
     *     {@code --reason $REASON --dry-run} would otherwise drop the dry run and publish for real
     */
    static Optional<String> option(List<String> args, String name) {
        int index = args.indexOf(name);
        if (index < 0) {
            return Optional.empty();
        }
        if (index + 1 >= args.size() || args.get(index + 1).startsWith("--")) {
            throw new IllegalArgumentException(name + " needs a value");
        }
        String value = args.get(index + 1);
        args.remove(index + 1);
        args.remove(index);
        return Optional.of(value);
    }

    private int usage(String problem) {
        out.println("ERROR " + problem);
        out.println("""
                usage: ops-cli [--bootstrap host:port] <command>
                  inventory                     dead-letter topics and how many records each retains
                  list <dlt>                    parked records, their failure and the replay decision
                  replay <dlt> --operator NAME --reason TEXT (--ready-url URL | --skip-ready-check)
                         [--record dlt:p:o]... [--dry-run]
                  resolve <dlt> --operator NAME --reason TEXT
                                                settle replays left in doubt by looking for them in the original topic
                  status <dlt>                  outcome of the audited replays (consumed, parked again, ...)
                  audit                         the whole replay audit trail""");
        return 1;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max) + "...";
    }
}
