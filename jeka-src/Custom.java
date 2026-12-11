import aQute.bnd.osgi.Analyzer;
import aQute.bnd.osgi.Jar;
import dev.jeka.core.api.project.JkProject;
import dev.jeka.core.api.system.JkLog;
import dev.jeka.core.tool.JkDep;
import dev.jeka.core.tool.JkPostInit;
import dev.jeka.core.tool.KBean;
import dev.jeka.core.tool.builtins.project.ProjectKBean;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/*
 * What jeka.properties can't declare.
 */
@JkDep("biz.aQute.bnd:biz.aQute.bndlib:7.1.0")
class Custom extends KBean {

    @JkPostInit
    private void postInit(ProjectKBean projectKBean) {
        JkProject project = projectKBean.project;

        // module-info.java lives in its own folder (Gradle: org.beryx.jar 'moduleConfig').
        // Compiling it with the main sources puts module-info.class at the root of the jar, as Gradle does.
        project.compilation.layout.addSources("src/main/module");

        // JeKa has no OSGi support: add the bundle headers with bnd, as Gradle's biz.aQute.bnd.builder does.
        // The instructions are those of the 'bundle' task of build.gradle.
        project.pack.actions.append("add-osgi-headers", () -> addOsgiHeaders(project));
    }

    private static void addOsgiHeaders(JkProject project) {
        Path jarPath = project.artifactLocator.getMainArtifactPath();
        Path tmp = jarPath.resolveSibling(jarPath.getFileName() + ".bnd");
        try (Jar jar = new Jar(jarPath.toFile()); Analyzer analyzer = new Analyzer(jar)) {
            analyzer.setProperty("Bundle-Name", "rxjava");
            analyzer.setProperty("Bundle-Version", project.getVersion().toString().replace("-SNAPSHOT", ".SNAPSHOT"));
            analyzer.setProperty("Bundle-Vendor", "RxJava Contributors");
            analyzer.setProperty("Bundle-Description", "Reactive Extensions for the JVM - a library for composing "
                    + "asynchronous and event-based programs using observable sequences for the Java VM.");
            analyzer.setProperty("Bundle-DocURL", "https://github.com/ReactiveX/RxJava");
            analyzer.setProperty("Bundle-SymbolicName", "io.reactivex.rxjava4.rxjava");
            analyzer.setProperty("Eclipse-ExtensibleAPI", "true");
            analyzer.setProperty("Import-Package", "!org.junit,!junit.framework,!org.mockito.*,!org.testng.*,*");
            analyzer.setProperty("Export-Package", "!io.reactivex.rxjava4.internal.*,io.reactivex.rxjava4.*");
            analyzer.setProperty("-noextraheaders", "true");
            jar.setManifest(analyzer.calcManifest());
            jar.write(tmp.toFile());
            if (!analyzer.isOk()) {
                throw new IllegalStateException("bnd failed: " + analyzer.getErrors());
            }
            analyzer.getWarnings().forEach(JkLog::warn);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        try {
            Files.move(tmp, jarPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

}
