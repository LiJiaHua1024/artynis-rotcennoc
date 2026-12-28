import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * External launcher (tools/, never in mods/) booting real Fabric Loader 0.20.1 via Knot.init()
 * for symmetric baseline vs engine Task 10 Mixin audits, then running Task10AuditRunner inside
 * KnotClassLoader so every target class and every individual injection is observed.
 */
public final class Task10AuditLauncher {
    public static void main(String[] args) throws Exception {
        String side = System.getProperty("artynis.audit.side", "client").trim().toLowerCase();
        String outPath = System.getProperty("artynis.audit.out", "");
        String agentDir = System.getProperty("artynis.audit.agentDir", "");
        if (outPath.isBlank()) {
            throw new IllegalArgumentException("Missing -Dartynis.audit.out=<path>");
        }
        EnvType envType = "server".equals(side) ? EnvType.SERVER : EnvType.CLIENT;

        Knot knot = new Knot(envType);
        ClassLoader knotCl = knot.init(args);
        if (!agentDir.isBlank()) {
            Path p = Paths.get(agentDir).toAbsolutePath().normalize();
            knot.addToClassPath(p);
        }

        Class<?> runnerCls = Class.forName("Task10AuditRunner", true, knotCl);
        Method runMethod = runnerCls.getMethod("run", String.class, ClassLoader.class);
        runMethod.invoke(null, outPath, knotCl);
        System.exit(0);
    }
}
