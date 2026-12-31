import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.kernel.remap.ForgeModRemapper;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Runs targeted JUnit 5 kernel test classes/methods directly against a JAR-backed kernel
 * classpath (with build/classes/java/main excluded) so bytecode sabotages applied to the
 * kernel JAR are exercised without triggering Gradle recompilation.
 */
public final class Task25JUnitSabotageRunner {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: Task25JUnitSabotageRunner <outJson> <fqcn[#method]>...");
            System.exit(2);
        }
        Path outJson = Path.of(args[0]);

        URL kernelLoc = ForgeModRemapper.class.getProtectionDomain() != null
                && ForgeModRemapper.class.getProtectionDomain().getCodeSource() != null
                ? ForgeModRemapper.class.getProtectionDomain().getCodeSource().getLocation()
                : null;
        if (kernelLoc == null || !kernelLoc.getPath().endsWith(".jar")) {
            throw new IllegalStateException(
                    "Task25JUnitSabotageRunner requires kernel classes loaded from a .jar, got: " + kernelLoc
            );
        }

        LauncherDiscoveryRequestBuilder builder = LauncherDiscoveryRequestBuilder.request();
        for (int i = 1; i < args.length; i++) {
            String sel = args[i].trim();
            if (sel.isEmpty()) continue;
            int hash = sel.indexOf('#');
            if (hash > 0) {
                String clsName = sel.substring(0, hash);
                String methName = sel.substring(hash + 1);
                Class<?> testCls = Class.forName(clsName);
                int matchedMethods = 0;
                for (java.lang.reflect.Method m : testCls.getDeclaredMethods()) {
                    if (methName.equals(m.getName())) {
                        builder.selectors(DiscoverySelectors.selectMethod(testCls, m));
                        matchedMethods++;
                    }
                }
                if (matchedMethods == 0) {
                    throw new NoSuchMethodException(clsName + "#" + methName);
                }
            } else {
                builder.selectors(DiscoverySelectors.selectClass(Class.forName(sel)));
            }
        }
        LauncherDiscoveryRequest request = builder.build();

        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        Launcher launcher = LauncherFactory.create();
        launcher.registerTestExecutionListeners(listener);
        launcher.execute(request);

        TestExecutionSummary summary = listener.getSummary();
        long found = summary.getTestsFoundCount();
        long succeeded = summary.getTestsSucceededCount();
        long failed = summary.getTotalFailureCount();

        JsonObject root = new JsonObject();
        root.addProperty("kernel_code_source", kernelLoc.toString());
        root.addProperty("tests_found", found);
        root.addProperty("tests_succeeded", succeeded);
        root.addProperty("tests_failed", failed);

        JsonArray failArr = new JsonArray();
        for (TestExecutionSummary.Failure f : summary.getFailures()) {
            JsonObject fo = new JsonObject();
            fo.addProperty("test", f.getTestIdentifier().getDisplayName());
            fo.addProperty("unique_id", f.getTestIdentifier().getUniqueId());
            Throwable ex = f.getException();
            fo.addProperty("exception", ex == null ? "<null>" : (ex.getClass().getName() + ": " + ex.getMessage()));
            failArr.add(fo);
        }
        root.add("failures", failArr);

        Files.createDirectories(outJson.toAbsolutePath().getParent());
        Files.writeString(
                outJson,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root),
                StandardCharsets.UTF_8
        );

        System.out.println("[task25-junit] found=" + found + " succeeded=" + succeeded + " failed=" + failed
                + " kernel=" + kernelLoc);
        for (TestExecutionSummary.Failure f : summary.getFailures()) {
            Throwable ex = f.getException();
            System.out.println("  FAIL " + f.getTestIdentifier().getDisplayName() + " -> "
                    + (ex == null ? "<null>" : ex.getClass().getSimpleName() + ": " + ex.getMessage()));
        }

        if (found == 0 || failed > 0) {
            System.exit(1);
        }
    }
}
