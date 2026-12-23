package io.github.pickleflow.editor.intellij.java;

import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;

/**
 * The projects the light tests edit glue in. Glue is read as the indexer reads it, by types, which resolve only with a
 * JDK, as every project the plugin serves has one: the test IDE ships no mock JDK, so the tests take the running one.
 */
final class PickleFlowTestProjects {

    /** A Java project on the running JDK. */
    static final LightProjectDescriptor WITH_JDK = new DefaultLightProjectDescriptor(PickleFlowTestProjects::jdk);

    private PickleFlowTestProjects() {}

    /** @return the running JDK, as a project's */
    static Sdk jdk() {
        return JavaSdk.getInstance().createJdk("test-jdk", System.getProperty("java.home"), false);
    }
}
