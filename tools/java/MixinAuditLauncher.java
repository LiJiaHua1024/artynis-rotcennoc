import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

/**
 * External launcher (lives in tools/, never in mods/) that boots real Fabric Loader 0.20.1
 * via Knot.init() for both baseline (no Artynis jars) and engine (with Artynis jars) runs,
 * then executes MixinAuditRunner inside KnotClassLoader so every Mixin is forced to apply.
 */
public final class MixinAuditLauncher {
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

        Class<?> runnerCls = Class.forName("MixinAuditRunner", true, knotCl);
        Method runMethod = runnerCls.getMethod("run", String.class, ClassLoader.class);
        runMethod.invoke(null, outPath, knotCl);
        System.exit(0);
    }
}
