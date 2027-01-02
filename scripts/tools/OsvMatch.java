import com.fasterxml.jackson.databind.*;
import org.apache.maven.artifact.versioning.ComparableVersion;
import java.nio.file.*;
import java.util.*;

/**
 * Matches resolved Maven coordinates (group:artifact:version per line) against the OSV advisories of the Maven
 * ecosystem: explicit affected versions and ECOSYSTEM ranges, compared with Maven's own ComparableVersion. Used by
 * scripts/check-dependency-vulnerabilities.sh. Exits 0 when no advisory matches and 3 when one does; any other code
 * means that the comparison was not done (an uncaught exception ends the JVM with 1).
 */
public class OsvMatch {
    public static void main(String[] args) throws Exception {
        // one artifact can have several versions: each module resolves its own
        Map<String, Set<String>> deps = new TreeMap<>();
        List<String> lines = Files.readAllLines(Path.of(args[0]));
        if (lines.isEmpty()) throw new IllegalArgumentException("no dependency to compare");
        for (String line : lines) {
            String[] p = line.split(":");
            if (p.length != 3) throw new IllegalArgumentException("not group:artifact:version: " + line);
            deps.computeIfAbsent(p[0] + ":" + p[1], k -> new TreeSet<>()).add(p[2]);
        }
        ObjectMapper json = new ObjectMapper();
        int hits = 0;
        int affectedPackages = 0;
        try (var files = Files.list(Path.of(args[1]))) {
            for (Path f : (Iterable<Path>) files::iterator) {
                JsonNode adv = json.readTree(f.toFile());
                if (adv.has("withdrawn")) continue;
                for (JsonNode aff : adv.path("affected")) {
                    String name = aff.path("package").path("name").asText();
                    if (!name.isEmpty()) affectedPackages++;
                    for (String v : deps.getOrDefault(name, Set.of())) {
                        if (!affected(aff, v)) continue;
                        hits++;
                        String sev = adv.path("database_specific").path("severity").asText("?");
                        System.out.println(name + ":" + v + "\t" + adv.path("id").asText() + "\t"
                                + adv.path("aliases").toString() + "\t" + sev + "\t" + fixed(aff) + "\t"
                                + adv.path("summary").asText());
                    }
                }
            }
        }
        if (affectedPackages == 0) throw new IllegalStateException("no advisory names an affected package");
        System.err.println("dependencies=" + lines.size() + " matches=" + hits);
        System.exit(hits == 0 ? 0 : 3);
    }

    static boolean affected(JsonNode aff, String version) {
        for (JsonNode v : aff.path("versions")) if (v.asText().equals(version)) return true;
        ComparableVersion cv = new ComparableVersion(version);
        for (JsonNode range : aff.path("ranges")) {
            if (!"ECOSYSTEM".equals(range.path("type").asText())) continue;
            ComparableVersion introduced = null;
            for (JsonNode e : range.path("events")) {
                if (e.has("introduced")) {
                    String i = e.get("introduced").asText();
                    introduced = i.equals("0") ? new ComparableVersion("0") : new ComparableVersion(i);
                } else if (e.has("fixed") && introduced != null) {
                    if (cv.compareTo(introduced) >= 0 && cv.compareTo(new ComparableVersion(e.get("fixed").asText())) < 0) return true;
                    introduced = null;
                } else if (e.has("last_affected") && introduced != null) {
                    if (cv.compareTo(introduced) >= 0 && cv.compareTo(new ComparableVersion(e.get("last_affected").asText())) <= 0) return true;
                    introduced = null;
                }
            }
            if (introduced != null && cv.compareTo(introduced) >= 0) return true;
        }
        return false;
    }

    static String fixed(JsonNode aff) {
        List<String> f = new ArrayList<>();
        for (JsonNode r : aff.path("ranges")) for (JsonNode e : r.path("events")) if (e.has("fixed")) f.add(e.get("fixed").asText());
        return "fixed:" + f;
    }
}
