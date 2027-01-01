package io.github.lijiahua1024.rotcennoc.verifier.harness;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Auto-discovery registry for per-question {@link QuestionScenario} implementations (D35).
 *
 * <p>Reads the build-generated resource {@code /META-INF/artynis-question-scenarios.txt}, which
 * {@code verifier/harness/build.gradle} synthesizes by scanning {@code questions/*.java}. Adding
 * a new question never edits any shared file in git.
 */
public final class QuestionScenarioRegistry {
    public static final String INDEX_RESOURCE = "/META-INF/artynis-question-scenarios.txt";

    // A fresh scenario instance is created for every get() call: scenarios must never keep state between
    // executions (daemon-mode swap-in / swap-back runs the same question several times in one JVM).
    private static volatile Map<String, Class<? extends QuestionScenario>> loaded;

    private QuestionScenarioRegistry() {
    }

    public static QuestionScenario get(String id) {
        Class<? extends QuestionScenario> cls = ensureLoaded().get(id);
        if (cls == null) {
            return null;
        }
        try {
            return cls.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to instantiate QuestionScenario " + cls.getName(), e);
        }
    }

    public static boolean contains(String id) {
        return ensureLoaded().containsKey(id);
    }

    public static List<String> allIds() {
        return List.copyOf(ensureLoaded().keySet());
    }

    public static List<QuestionScenario> allScenarios() {
        List<QuestionScenario> out = new ArrayList<>();
        for (String id : ensureLoaded().keySet()) {
            out.add(get(id));
        }
        return Collections.unmodifiableList(out);
    }

    private static Map<String, Class<? extends QuestionScenario>> ensureLoaded() {
        Map<String, Class<? extends QuestionScenario>> existing = loaded;
        if (existing != null) {
            return existing;
        }
        synchronized (QuestionScenarioRegistry.class) {
            if (loaded != null) {
                return loaded;
            }
            Map<String, Class<? extends QuestionScenario>> map = new LinkedHashMap<>();
            Set<String> legacy = new HashSet<>(Scenarios.ALL);
            List<String> classNames = readIndexClassNames();
            ClassLoader cl = QuestionScenarioRegistry.class.getClassLoader();
            for (String fqcn : classNames) {
                try {
                    Class<?> cls = Class.forName(fqcn, true, cl);
                    Object inst = cls.getDeclaredConstructor().newInstance();
                    if (!(inst instanceof QuestionScenario qs)) {
                        throw new IllegalStateException("Indexed class does not implement QuestionScenario: " + fqcn);
                    }
                    String qid = qs.questionId();
                    if (qid == null || qid.isBlank()) {
                        throw new IllegalStateException("QuestionScenario returned blank questionId: " + fqcn);
                    }
                    if (legacy.contains(qid)) {
                        throw new IllegalStateException("QuestionScenario ID collides with legacy scenario: " + qid);
                    }
                    Class<? extends QuestionScenario> prev = map.putIfAbsent(qid, cls.asSubclass(QuestionScenario.class));
                    if (prev != null) {
                        throw new IllegalStateException("Duplicate QuestionScenario ID '" + qid + "': "
                                + prev.getName() + " and " + fqcn);
                    }
                } catch (RuntimeException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IllegalStateException("Failed to instantiate QuestionScenario " + fqcn, e);
                }
            }
            loaded = Collections.unmodifiableMap(map);
            return loaded;
        }
    }

    private static List<String> readIndexClassNames() {
        try (InputStream is = QuestionScenarioRegistry.class.getResourceAsStream(INDEX_RESOURCE)) {
            if (is == null) {
                return List.of();
            }
            List<String> names = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                        names.add(trimmed);
                    }
                }
            }
            return names;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read " + INDEX_RESOURCE, e);
        }
    }
}
